package dev.redcoder.rewindsystem;

import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * Catches block changes that fire no Bukkit event (other plugins using setType/NMS, redstone,
 * physics...). Chunks around players are snapshotted round-robin; the comparison runs async.
 * Timing is only as exact as the scan interval.
 */
final class ChunkScanner {
    private record ChunkKey(String world, int x, int z) {}
    private record Job(ChunkKey key, ChunkSnapshot old, ChunkSnapshot now, int minY, int maxY, int tick) {}

    private final RewindSystemPlugin plugin;
    private final RecordingSession session;
    private final Settings cfg;
    private final Map<ChunkKey, ChunkSnapshot> last = new HashMap<>();
    private int cursor;
    private volatile boolean busy;
    private volatile boolean closed;

    ChunkScanner(RewindSystemPlugin plugin, RecordingSession session) {
        this.plugin = plugin;
        this.session = session;
        this.cfg = plugin.settings();
    }

    void close() {
        closed = true;
        last.clear();
    }

    /** Main thread. */
    void scan(int tick) {
        if (busy || closed) return;
        Map<ChunkKey, int[]> wanted = new LinkedHashMap<>();
        int r = cfg.scanRadius;
        int vr = cfg.scanVertical;
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (!session.isTracked(w)) continue;
            Location l = p.getLocation();
            int pcx = l.getBlockX() >> 4;
            int pcz = l.getBlockZ() >> 4;
            int minY = vr > 0 ? Math.max(w.getMinHeight(), l.getBlockY() - vr) : w.getMinHeight();
            int maxY = vr > 0 ? Math.min(w.getMaxHeight() - 1, l.getBlockY() + vr) : w.getMaxHeight() - 1;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    if (!w.isChunkLoaded(cx, cz)) continue;
                    ChunkKey k = new ChunkKey(w.getName(), cx, cz);
                    int[] b = wanted.get(k);
                    if (b == null) {
                        wanted.put(k, new int[]{minY, maxY});
                    } else {
                        b[0] = Math.min(b[0], minY);
                        b[1] = Math.max(b[1], maxY);
                    }
                }
            }
        }
        last.keySet().retainAll(wanted.keySet());
        if (wanted.isEmpty()) return;

        List<ChunkKey> keys = new ArrayList<>(wanted.keySet());
        int n = keys.size();
        int budget = Math.min(cfg.scanChunksPerRun, n);
        List<Job> jobs = new ArrayList<>();
        for (int i = 0; i < budget; i++) {
            cursor = (cursor + 1) % n;
            ChunkKey k = keys.get(cursor);
            World w = Bukkit.getWorld(k.world());
            if (w == null) continue;
            ChunkSnapshot now = w.getChunkAt(k.x(), k.z()).getChunkSnapshot(false, false, false);
            ChunkSnapshot old = last.put(k, now);
            int[] b = wanted.get(k);
            if (old != null) jobs.add(new Job(k, old, now, b[0], b[1], tick));
        }
        if (jobs.isEmpty()) return;

        busy = true;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                for (Job j : jobs) diff(j);
            } catch (Throwable t) {
                plugin.getLogger().warning("Chunk scan failed: " + t.getMessage());
            } finally {
                busy = false;
            }
        });
    }

    /** Async: compares two snapshots and hands every difference to the session (thread-safe queue). */
    private void diff(Job j) {
        int baseX = j.key().x() << 4;
        int baseZ = j.key().z() << 4;
        int count = 0;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = j.minY(); y <= j.maxY(); y++) {
                    BlockData a = j.old().getBlockData(x, y, z);
                    BlockData b = j.now().getBlockData(x, y, z);
                    if (a.equals(b)) continue;
                    session.pushExternal(new RecordingSession.ExternalChange(j.key().world(),
                            baseX + x, y, baseZ + z, a.getAsString(), b.getAsString(), j.tick(), false));
                    if (++count > 300_000) return;
                }
            }
        }
    }
}
