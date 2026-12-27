//! load PORT THREADS CONNECTIONS STEP_SECONDS RATE,RATE,... OUT [CPU,CPU,...]
//!
//! Sends GET /orders/N at random moments with the given mean rates. A response time counts from the
//! moment a request was due, so a server that falls behind can't hide it. A rate of 0 means as fast
//! as the connections allow. OUT gets one record per request: due µs (u64), response µs (u32),
//! send delay µs while a connection was free (u32), all little-endian.
use std::collections::VecDeque;
use std::io::{ErrorKind, Read, Write};
use std::net::TcpStream;
use std::time::{Duration, Instant};

extern "C" {
    fn sched_setaffinity(pid: i32, size: usize, mask: *const u64) -> i32;
}

struct Conn {
    socket: TcpStream,
    due: Option<u64>,
    delay: u32,
    buffer: Vec<u8>,
    used: usize,
    need: usize,
}

fn open(port: u16) -> TcpStream {
    let socket = TcpStream::connect(("127.0.0.1", port)).expect("the server accepts");
    socket.set_nodelay(true).unwrap();
    socket.set_nonblocking(true).unwrap();
    socket
}

fn next(seed: &mut u64) -> u64 {
    *seed = seed.wrapping_add(0x9e37_79b9_7f4a_7c15);
    let mut z = *seed;
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    z ^ (z >> 31)
}

/// The length of the whole response once its head is there.
fn whole(data: &[u8]) -> Option<usize> {
    let end = data.windows(4).position(|w| w == b"\r\n\r\n")? + 4;
    let head = std::str::from_utf8(&data[..end]).expect("an ASCII head").to_ascii_lowercase();
    assert!(head.starts_with("http/1.1 200 "), "{head}");
    let length = head.split("content-length: ").nth(1).expect("a length").split("\r\n").next().unwrap();
    Some(end + length.parse::<usize>().unwrap())
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let port: u16 = args[1].parse().unwrap();
    let threads: usize = args[2].parse().unwrap();
    let connections: usize = args[3].parse::<usize>().unwrap() / threads;
    let step = (args[4].parse::<f64>().unwrap() * 1e6) as u64;
    let rates: Vec<f64> = args[5].split(',').map(|r| r.parse().unwrap()).collect();
    let cpus: Vec<usize> = args.get(7).map_or(vec![], |c| c.split(',').map(|c| c.parse().unwrap()).collect());
    let start = Instant::now() + Duration::from_millis(5);
    let workers: Vec<_> = (0..threads)
        .map(|index| {
            let (rates, cpu) = (rates.clone(), cpus.get(index).copied());
            std::thread::spawn(move || {
                if let Some(cpu) = cpu {
                    let mut mask = [0u64; 16];
                    mask[cpu / 64] |= 1 << (cpu % 64);
                    // SAFETY: `mask` holds the 128 bytes that the call reads.
                    assert_eq!(unsafe { sched_setaffinity(0, 128, mask.as_ptr()) }, 0);
                }
                worker(port, index as u64, threads as f64, connections, step, &rates, start)
            })
        })
        .collect();
    let mut out = std::io::BufWriter::new(std::fs::File::create(&args[6]).unwrap());
    let (mut sent, mut dropped, mut reopened) = (0u64, 0u64, 0u64);
    for w in workers {
        let (records, d, r) = w.join().expect("a load thread ends well");
        sent += records.len() as u64;
        dropped += d;
        reopened += r;
        for (due, time, delay) in records {
            out.write_all(&due.to_le_bytes()).unwrap();
            out.write_all(&time.to_le_bytes()).unwrap();
            out.write_all(&delay.to_le_bytes()).unwrap();
        }
    }
    out.flush().unwrap();
    println!("answered {sent}, never answered {dropped}, reopened {reopened}");
}

type Records = Vec<(u64, u32, u32)>;

fn worker(port: u16, index: u64, threads: f64, connections: usize, step: u64, rates: &[f64], start: Instant)
    -> (Records, u64, u64) {
    let mut conns: Vec<Conn> = (0..connections)
        .map(|_| Conn { socket: open(port), due: None, delay: 0, buffer: vec![0; 65536], used: 0, need: 0 })
        .collect();
    // Connections take turns, so that none is idle long enough for a server to close it.
    let mut free: VecDeque<usize> = (0..connections).collect();
    let mut seed = 0x5eed_0000 + index;
    let mut order = index;
    let end = step * rates.len() as u64;
    let (mut records, mut reopened) = (Records::with_capacity(4_000_000), 0);
    while Instant::now() < start {}
    let mut due = 0f64;
    // Since when a connection has been free without a break.
    let mut free_since = 0u64;
    loop {
        let now = start.elapsed().as_micros() as u64;
        while !free.is_empty() && (due as u64) < end {
            let rate = rates[(due as u64 / step) as usize];
            if rate > 0.0 && due as u64 > now || now >= end {
                break;
            }
            let at = if rate > 0.0 { due as u64 } else { now };
            let c = &mut conns[free.pop_front().unwrap()];
            order += threads as u64;
            let request = format!("GET /orders/{} HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n", order % 100_000);
            if c.socket.write(request.as_bytes()).ok() != Some(request.len()) {
                c.socket = open(port);
                reopened += 1;
                assert_eq!(c.socket.write(request.as_bytes()).unwrap(), request.len());
            }
            let sent = start.elapsed().as_micros() as u64;
            c.delay = (sent - at.max(free_since)).min(u32::MAX as u64) as u32;
            (c.due, c.used, c.need) = (Some(at), 0, 0);
            if rate > 0.0 {
                let unit = ((next(&mut seed) >> 11) as f64 + 1.0) / (1u64 << 53) as f64;
                due += -unit.ln() * 1e6 * threads / rate;
            } else {
                due = now as f64;
            }
        }
        let had_free = !free.is_empty();
        let mut waiting = 0;
        for (i, c) in conns.iter_mut().enumerate() {
            let Some(at) = c.due else { continue };
            waiting += 1;
            match c.socket.read(&mut c.buffer[c.used..]) {
                Ok(0) => panic!("the server closed a connection before its answer"),
                Ok(n) => {
                    c.used += n;
                    if c.need == 0 {
                        c.need = whole(&c.buffer[..c.used]).unwrap_or(0);
                    }
                    if c.need > 0 && c.used >= c.need {
                        assert_eq!(c.used, c.need);
                        assert_eq!(c.buffer[c.used - 1], b'}');
                        let done = start.elapsed().as_micros() as u64;
                        records.push((at, (done - at).min(u32::MAX as u64) as u32, c.delay));
                        c.due = None;
                        free.push_back(i);
                        if !had_free && free.len() == 1 {
                            free_since = done;
                        }
                    }
                }
                Err(e) if e.kind() == ErrorKind::WouldBlock => {}
                Err(e) => panic!("{e}"),
            }
        }
        if now >= end && (waiting == 0 || now >= end + 5_000_000) {
            // What was due and never sent, drawn from the same random sequence.
            let mut missed = waiting as u64;
            while (due as u64) < end {
                let rate = rates[(due as u64 / step) as usize];
                if rate == 0.0 { break; }
                let unit = ((next(&mut seed) >> 11) as f64 + 1.0) / (1u64 << 53) as f64;
                due += -unit.ln() * 1e6 * threads / rate;
                missed += 1;
            }
            return (records, missed, reopened);
        }
        if waiting == 0 {
            std::hint::spin_loop();
        }
    }
}
