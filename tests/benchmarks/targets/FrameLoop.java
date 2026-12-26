import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

/**
 * A fixed-timestep game loop. A world of tiles is loaded first and stays, mostly unchanged. Each step
 * moves the entities, replaces a few of them and a few things in the world (long-lived objects), makes
 * a burst of particles (gone at the end of the step) and records events (kept for two seconds).
 *
 * <p>Arguments, as {@code name=value}: {@code world} is the size of the loaded world in megabytes,
 * about, and {@code steps} the number of steps. {@code pause-at=N pause-ms=M} makes step N (counted
 * from 1) take M milliseconds longer, for checking the benchmark itself.
 *
 * <p>{@code frame-ms} 0 runs the steps back to back. Above 0 it paces them: each step is due that long
 * after the one before was due, the loop sleeps until then, and a step already due starts at once. So
 * after a step that ran past the next one's time the next starts at once, after one that ran past two
 * the one after that does too, and the schedule goes on from there: two starts can be closer together
 * than {@code frame-ms}. A step is timed from when it starts, so a late wake-up is not in its time.
 *
 * <p>Standard output is the state of the game, which does not depend on timing. Standard error has
 * the figures: {@code load NANOS}, one {@code step NANOS USED} for each step, where USED is the heap
 * in use after it, {@code live BYTES}, the heap in use after {@code System.gc()} at the end, and
 * {@code loop START END}, the clock at both ends of the loop. The program then writes {@code done} to standard
 * output and waits for the end of standard input, so that its memory can be read.
 */
public class FrameLoop {
    private static final int CHUNK = 1024;
    private static final int ENTITIES = 5000;
    private static final int REPLACED_ENTITIES = 20;
    private static final int REPLACED_PROPS = 16;
    private static final int PARTICLES = 20_000;
    private static final int EVENT_STEPS = 120;
    /** What a tile and its prop take, about, counting the reference to the tile. */
    private static final int TILE_BYTES = 72;

    private static final class Prop {
        final int id;
        double wear;

        Prop(int id) {
            this.id = id;
        }
    }

    private static final class Tile {
        final int ground;
        final int height;
        Prop prop;

        Tile(int ground, int height, Prop prop) {
            this.ground = ground;
            this.height = height;
            this.prop = prop;
        }
    }

    private static final class Entity {
        float x;
        float y;
        float vx;
        float vy;
        int health;

        Entity(float x, float y, float vx, float vy, int health) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.health = health;
        }
    }

    private static final class Particle {
        float x;
        float y;
        final float vx;
        final float vy;

        Particle(float x, float y, float vx, float vy) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
        }
    }

    private record Event(int step, String text) {
    }

    private final Tile[][] world;
    private final int tiles;
    private final Entity[] entities = new Entity[ENTITIES];
    private final List<List<Event>> events = new ArrayList<>();
    private long seed = 156;
    private long checksum;
    private int nextProp;

    private FrameLoop(int worldMegabytes) {
        int chunks = Math.max(1, (int) (worldMegabytes * 1_000_000L / TILE_BYTES / CHUNK));
        tiles = chunks * CHUNK;
        world = new Tile[chunks][CHUNK];
        for (Tile[] chunk : world) {
            for (int i = 0; i < CHUNK; i++) {
                chunk[i] = new Tile(random(8), random(64), new Prop(nextProp++));
            }
        }
        for (int i = 0; i < ENTITIES; i++) {
            entities[i] = spawn();
        }
        for (int i = 0; i < EVENT_STEPS; i++) {
            events.add(new ArrayList<>());
        }
    }

    private int random(int bound) {
        seed = seed * 6364136223846793005L + 1442695040888963407L;
        return (int) ((seed >>> 33) % bound);
    }

    private Entity spawn() {
        return new Entity(random(1000), random(1000), random(21) - 10, random(21) - 10, 50 + random(100));
    }

    private Tile tile(int index) {
        return world[index / CHUNK][index % CHUNK];
    }

    private void step(int step) {
        float dt = 1.0f / 60;
        List<Event> happened = new ArrayList<>();
        for (int i = 0; i < ENTITIES; i++) {
            Entity e = entities[i];
            e.x += e.vx * dt;
            e.y += e.vy * dt;
            if (e.x < 0 || e.x > 1000) {
                e.vx = -e.vx;
            }
            if (e.y < 0 || e.y > 1000) {
                e.vy = -e.vy;
            }
            Tile under = tile(((int) Math.abs(e.x * 977 + e.y * 7919) + i) % tiles);
            if (under.height > 60) {
                e.health--;
                under.prop.wear += dt;
            }
            checksum += under.ground + under.prop.id % 7;
            if (e.health <= 0) {
                happened.add(new Event(step, "entity " + i + " fell at step " + step));
                entities[i] = spawn();
            }
        }
        for (int i = 0; i < REPLACED_ENTITIES; i++) {
            entities[random(ENTITIES)] = spawn();
        }
        for (int i = 0; i < REPLACED_PROPS; i++) {
            tile(random(tiles)).prop = new Prop(nextProp++);
        }
        List<Particle> particles = new ArrayList<>();
        for (int i = 0; i < PARTICLES; i++) {
            Entity source = entities[i % ENTITIES];
            particles.add(new Particle(source.x, source.y, (i % 17) - 8, (i % 13) - 6));
        }
        float spread = 0;
        for (Particle p : particles) {
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            spread += Math.abs(p.x - p.y);
        }
        checksum = checksum * 31 + (long) spread;
        events.set(step % EVENT_STEPS, happened);
    }

    public static void main(String[] args) throws IOException {
        int worldMegabytes = 8;
        int steps = 3600;
        double frameMillis = 0;
        int pauseAt = 0;
        long pauseMillis = 0;
        for (String arg : args) {
            int equals = arg.indexOf('=');
            String name = arg.substring(0, equals);
            String value = arg.substring(equals + 1);
            switch (name) {
                case "world" -> worldMegabytes = Integer.parseInt(value);
                case "steps" -> steps = Integer.parseInt(value);
                case "frame-ms" -> frameMillis = Double.parseDouble(value);
                case "pause-at" -> pauseAt = Integer.parseInt(value);
                case "pause-ms" -> pauseMillis = Long.parseLong(value);
                default -> throw new IllegalArgumentException(arg);
            }
        }
        long[] took = new long[steps];
        long[] used = new long[steps];
        Runtime runtime = Runtime.getRuntime();
        long loading = System.nanoTime();
        FrameLoop game = new FrameLoop(worldMegabytes);
        long loaded = System.nanoTime() - loading;
        long usedBefore = runtime.totalMemory() - runtime.freeMemory();
        long period = (long) (frameMillis * 1_000_000);
        long due = System.nanoTime();
        long began = due;
        for (int step = 0; step < steps; step++) {
            if (period > 0) {
                long wait;
                while ((wait = due - System.nanoTime()) > 0) {
                    LockSupport.parkNanos(wait);
                }
                due = Math.max(due + period, System.nanoTime());
            }
            long start = System.nanoTime();
            game.step(step);
            if (step + 1 == pauseAt) {
                long end = System.nanoTime() + pauseMillis * 1_000_000;
                while (System.nanoTime() < end) {
                    Thread.onSpinWait();
                }
            }
            took[step] = System.nanoTime() - start;
            used[step] = runtime.totalMemory() - runtime.freeMemory();
        }
        long ended = System.nanoTime();
        System.gc();
        long live = runtime.totalMemory() - runtime.freeMemory();

        int recorded = 0;
        for (List<Event> list : game.events) {
            for (Event event : list) {
                recorded += event.text().length() + event.step() % 3;
            }
        }
        long health = 0;
        for (Entity e : game.entities) {
            health += e.health;
        }
        System.out.println("tiles " + game.tiles + " steps " + steps);
        System.out.println("checksum " + game.checksum + " health " + health + " events " + recorded);
        System.out.flush();

        StringBuilder figures = new StringBuilder();
        figures.append("load ").append(loaded).append('\n');
        figures.append("before ").append(usedBefore).append('\n');
        for (int i = 0; i < steps; i++) {
            figures.append("step ").append(took[i]).append(' ').append(used[i]).append('\n');
        }
        figures.append("live ").append(live).append('\n');
        figures.append("loop ").append(began).append(' ').append(ended).append('\n');
        System.err.print(figures);
        System.err.flush();
        System.out.println("done");
        System.out.flush();
        System.in.read();
    }
}
