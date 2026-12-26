//! The frame table's encoding, written by the compiler and read by the runtime at startup.
//!
//! The table is one byte stream of unsigned LEB128 numbers and raw string bytes, in this order:
//!
//! - the string count, then each string as its byte length and its UTF-8 bytes
//! - the method count, then each method as its class, name and file + 1 (0 for none), which
//!   index the strings, and its flags
//! - the frame count, then each frame as its method, line + 1 (0 for none) and caller frame
//!   + 1 (0 for none)
//! - the message count, then each distinct null message as what the instruction was doing (a
//!   `NULL_*`), the string it names, a `SOURCE_*` and, unless that is `SOURCE_NONE`, the string
//!   naming where the null came from
//! - the report count, then for each frame that reports a null reference, in frame order, its
//!   distance from the previous one (from 0 for the first) and its message
//! - the function count, then each function's site count and its sites, each as the distance
//!   of its return offset from the previous site's (from 0 for the first) and its frame
//!
//! Function addresses are relocations, so they live outside the stream: one pointer per
//! function, in stream order.

/// Method flag: the class belongs to the standard library.
pub const METHOD_LIBRARY: u32 = 1;
/// Method flag: the method's frames never appear in a trace.
pub const METHOD_HIDDEN: u32 = 2;
/// Method flag: the class is a `System.Logger`, so a log record's source is never its frame.
pub const METHOD_LOGGER: u32 = 4;

/// `Cannot invoke "<name>"`.
pub const NULL_INVOKE: u32 = 0;
/// `Cannot read field "<name>"`.
pub const NULL_READ_FIELD: u32 = 1;
/// `Cannot assign field "<name>"`.
pub const NULL_ASSIGN_FIELD: u32 = 2;
/// The name is the whole text of the action.
pub const NULL_FIXED: u32 = 3;

/// The message does not say where the null came from.
pub const SOURCE_NONE: u32 = 0;
/// `because "<source>" is null`.
pub const SOURCE_EXPRESSION: u32 = 1;
/// `because the return value of "<source>" is null`.
pub const SOURCE_RESULT: u32 = 2;

/// The frame table a compiled program registers. Field layout is part of the ABI contract with
/// `brolgac/src/codegen/frame_table.rs`.
#[repr(C)]
pub struct FrameTable {
    pub stream: *const u8,
    pub stream_len: usize,
    pub funcs: *const *const u8,
    pub funcs_len: usize,
}

pub fn write(out: &mut Vec<u8>, mut value: u32) {
    loop {
        let byte = (value & 0x7f) as u8;
        value >>= 7;
        if value == 0 {
            out.push(byte);
            return;
        }
        out.push(byte | 0x80);
    }
}

pub fn write_optional(out: &mut Vec<u8>, value: Option<u32>) {
    write(out, value.map_or(0, |v| v + 1));
}

pub struct Reader<'a> {
    bytes: &'a [u8],
    at: usize,
}

impl<'a> Reader<'a> {
    pub fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, at: 0 }
    }

    pub fn number(&mut self) -> u32 {
        let mut value = 0u32;
        let mut shift = 0;
        loop {
            let byte = self.bytes[self.at];
            self.at += 1;
            value |= u32::from(byte & 0x7f) << shift;
            if byte & 0x80 == 0 {
                return value;
            }
            shift += 7;
        }
    }

    pub fn optional(&mut self) -> Option<u32> {
        self.number().checked_sub(1)
    }

    pub fn bytes(&mut self, len: usize) -> &'a [u8] {
        let bytes = &self.bytes[self.at..self.at + len];
        self.at += len;
        bytes
    }

    pub fn is_at_end(&self) -> bool {
        self.at == self.bytes.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn numbers_round_trip() {
        let values = [0, 1, 127, 128, 300, 65_535, u32::MAX - 1];
        let mut out = Vec::new();
        for &v in &values {
            write(&mut out, v);
            write_optional(&mut out, Some(v));
        }
        write_optional(&mut out, None);
        let mut r = Reader::new(&out);
        for &v in &values {
            assert_eq!(r.number(), v);
            assert_eq!(r.optional(), Some(v));
        }
        assert_eq!(r.optional(), None);
        assert!(r.is_at_end());
    }
}
