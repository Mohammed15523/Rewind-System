package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.io.Codec;
import dev.redcoder.rewindsystem.io.EffectCodec;
import dev.redcoder.rewindsystem.io.StreamWriter;
import dev.redcoder.rewindsystem.model.*;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/** One live recording. Everything here runs on the main thread except file writing. */
public final class RecordingSession {
    private static final BlockFace[] FACES = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private record BlockKey(String world, int x, int y, int z) {}
    private record Pending(BlockSnap before, boolean items) {}
    private record Recent(int tick, String after) {}

    /** A block change found by the world-edit hook or the chunk scanner (not by a Bukkit event). */
    public record ExternalChange(String world, int x, int y, int z, String before, String after,
                                 int tick, boolean exact) {}

    private final RewindSystemPlugin plugin;
    private final Settings cfg;
    public final SessionData data;

    private StreamWriter wBlocks, wPlayers, wEntities, wWorlds, wEvents;
    private final ConcurrentLinkedQueue<ExternalChange> external = new ConcurrentLinkedQueue<>();
    private final Map<BlockKey, Recent> recent = new HashMap<>();
    private ChunkScanner scanner;
    private int tick;
    private boolean running;
    private BukkitTask tickTask, drainTask;

    private final Map<BlockKey, Pending> pending = new LinkedHashMap<>();
    private final Map<UUID, Map<BlockKey, BlockSnap>> openContainers = new HashMap<>();
    private final Map<UUID, EntitySample> lastEntity = new HashMap<>();

    public RecordingSession(RewindSystemPlugin plugin, String name, File folder) {
        this.plugin = plugin;
        this.cfg = plugin.settings();
        this.data = new SessionData(name, folder);
    }

    public int tick() { return tick; }
    public boolean isRunning() { return running; }

    // ------------------------------------------------------------- lifecycle

    public void start() throws IOException {
        data.folder.mkdirs();
        var log = plugin.getLogger();
        wBlocks = new StreamWriter(new File(data.folder, "blocks.dat.gz"), log);
        wPlayers = new StreamWriter(new File(data.folder, "players.dat.gz"), log);
        wEntities = new StreamWriter(new File(data.folder, "entities.dat.gz"), log);
        wWorlds = new StreamWriter(new File(data.folder, "world.dat.gz"), log);
        wEvents = new StreamWriter(new File(data.folder, "events.dat.gz"), log);

        data.startedAt = System.currentTimeMillis();
        data.serverTickStart = Bukkit.getCurrentTick();
        running = true;
        sampleAll(true);
        if (cfg.blocksEnabled && cfg.scanEnabled) scanner = new ChunkScanner(plugin, this);
        plugin.storage().saveMeta(data);

        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::onTick, 1L, 1L);
        long period = Math.max(20L, cfg.autosaveSeconds * 20L);
        drainTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::drain, period, period);
    }

    public void stop() {
        if (!running) return;
        drainExternal();
        flushPending();
        running = false;
        if (scanner != null) scanner.close();
        // external changes carry their own (earlier) ticks: keep the timeline sorted
        data.blocks.sort(Comparator.comparingInt(BlockChange::tick));
        if (tickTask != null) tickTask.cancel();
        if (drainTask != null) drainTask.cancel();
        try {
            sampleAll(true);
        } catch (Exception ex) {
            plugin.getLogger().warning("Final snapshot failed: " + ex.getMessage());
        }
        data.endTick = tick;
        data.ended = true;
        data.endedAt = System.currentTimeMillis();
        data.playhead = tick;
        plugin.storage().saveMeta(data);
        wBlocks.close();
        wPlayers.close();
        wEntities.close();
        wWorlds.close();
        wEvents.close();
    }

    private void drain() {
        wEvents.drain();
        wBlocks.drain();
        wPlayers.drain();
        wEntities.drain();
        wWorlds.drain();
    }

    private void onTick() {
        if (!running) return;
        tick++;
        data.endTick = tick;

        if (!pending.isEmpty()) flushPending();
        drainExternal();
        if (scanner != null && tick % cfg.scanInterval == 0) scanner.scan(tick);
        if (tick % 200 == 0) recent.values().removeIf(r -> tick - r.tick() > 1200);
        if (cfg.playersEnabled && tick % cfg.playersInterval == 0) samplePlayers(false);
        if (cfg.entitiesEnabled && tick % cfg.entInterval == 0) sampleEntities();
        if (cfg.envEnabled && tick % cfg.envInterval == 0) sampleWorlds();

        if (cfg.maxDurationMinutes > 0 && tick >= cfg.maxDurationMinutes * 1200) {
            plugin.autoStop("maximum duration reached");
            return;
        }
        if (cfg.maxBlockChanges > 0 && data.blocks.size() >= cfg.maxBlockChanges) {
            plugin.autoStop("block change limit reached");
            return;
        }
        if (tick % (cfg.autosaveSeconds * 20) == 0) plugin.storage().saveMeta(data);
    }

    public boolean isTracked(World w) {
        String n = w.getName().toLowerCase(Locale.ROOT);
        return switch (cfg.worldMode) {
            case "WHITELIST" -> cfg.worldList.contains(n);
            case "BLACKLIST" -> !cfg.worldList.contains(n);
            default -> true;
        };
    }

    // ------------------------------------------------------------------ cuts

    public Cut addCut(String label, CommandSender by) {
        flushPending();
        if (cfg.cutForceSnapshot) sampleAll(true);
        int id = data.cuts.size() + 1;
        String name = label == null || label.isBlank() ? "Cut " + id : label;
        String world = "";
        double x = 0, y = 0, z = 0;
        if (by instanceof Player p) {
            Location l = p.getLocation();
            world = l.getWorld().getName();
            x = l.getX();
            y = l.getY();
            z = l.getZ();
        }
        Cut c = new Cut(id, tick, name, by.getName(), System.currentTimeMillis(), world, x, y, z);
        data.cuts.add(c);
        plugin.storage().saveMeta(data);
        return c;
    }

    // --------------------------------------------------------------- sampling

    private void sampleAll(boolean forceInventory) {
        if (cfg.playersEnabled) samplePlayers(forceInventory);
        if (cfg.entitiesEnabled) sampleEntities();
        if (cfg.envEnabled) sampleWorlds();
    }

    private void samplePlayers(boolean forceInventory) {
        boolean inv = cfg.invEnabled && (forceInventory || tick % cfg.invInterval == 0);
        for (Player p : Bukkit.getOnlinePlayers()) samplePlayer(p, inv);
    }

    private void samplePlayer(Player p, boolean withInventory) {
        if (cfg.ignoredPlayers.contains(p.getName().toLowerCase(Locale.ROOT))) return;
        if (!isTracked(p.getWorld())) return;
        Location l = p.getLocation();
        PlayerSample s = new PlayerSample(tick, p.getUniqueId(), p.getName(), p.getWorld().getName(),
                l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(),
                p.getHealth(), p.getFoodLevel(), p.getGameMode().ordinal(),
                p.getLevel(), p.getExp(), p.getInventory().getHeldItemSlot(),
                flagsOf(p), EffectCodec.encode(p.getActivePotionEffects()),
                withInventory ? serializeInventory(p) : null);
        data.players.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(s);
        wPlayers.enqueue(Codec.player(s));
    }

    private int flagsOf(Player p) {
        int f = 0;
        if (p.isSneaking()) f |= PlayerSample.SNEAKING;
        if (p.isSprinting()) f |= PlayerSample.SPRINTING;
        if (p.isSwimming()) f |= PlayerSample.SWIMMING;
        if (p.isGliding()) f |= PlayerSample.GLIDING;
        if (p.isSleeping()) f |= PlayerSample.SLEEPING;
        if (p.isFlying()) f |= PlayerSample.FLYING;
        if (p.isBlocking()) f |= PlayerSample.BLOCKING;
        if (plugin.isFakePlayer(p)) f |= PlayerSample.FAKE;
        return f;
    }

    /** A player joined while recording: start recording him right away (full snapshot). */
    public void playerJoined(Player p) {
        if (!running) return;
        PresenceEvent ev = new PresenceEvent(tick, true, p.getUniqueId(), p.getName(), plugin.isFakePlayer(p));
        data.presence.add(ev);
        wEvents.enqueue(Codec.presence(ev));
        if (cfg.playersEnabled) samplePlayer(p, cfg.invEnabled);
    }

    /** A player is leaving: save his final state (position, XP, effects, full inventory). */
    public void playerLeft(Player p) {
        if (!running) return;
        if (cfg.playersEnabled) samplePlayer(p, cfg.invEnabled);
        PresenceEvent ev = new PresenceEvent(tick, false, p.getUniqueId(), p.getName(), plugin.isFakePlayer(p));
        data.presence.add(ev);
        wEvents.enqueue(Codec.presence(ev));
    }

    /** Remembers commands of the fake player plugin (/fpp follow Bob ...) so actions can be replayed. */
    public void recordCommand(String sender, boolean player, String raw) {
        if (!running || !cfg.fakeEnabled) return;
        String line = raw.trim();
        if (line.startsWith("/")) line = line.substring(1);
        if (line.isEmpty()) return;
        String label = line.split("\\s+")[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        if (!cfg.fakeLabels.contains(label)) return;
        if (line.length() > 1000) line = line.substring(0, 1000);
        CommandEntry c = new CommandEntry(tick, sender, player, line);
        data.commands.add(c);
        wEvents.enqueue(Codec.command(c));
    }

    private byte[] serializeInventory(Player p) {
        try {
            ItemStack[] raw = p.getInventory().getContents();
            ItemStack[] clean = new ItemStack[raw.length];
            for (int i = 0; i < raw.length; i++) {
                clean[i] = raw[i] == null ? new ItemStack(org.bukkit.Material.AIR) : raw[i];
            }
            return ItemStack.serializeItemsAsBytes(clean);
        } catch (Exception ex) {
            return null;
        }
    }

    private void sampleWorlds() {
        for (World w : Bukkit.getWorlds()) {
            if (!isTracked(w)) continue;
            WorldSample s = new WorldSample(tick, w.getName(), w.getFullTime(), w.hasStorm(), w.isThundering(),
                    w.getWeatherDuration(), w.getThunderDuration());
            data.worlds.computeIfAbsent(w.getName(), k -> new ArrayList<>()).add(s);
            wWorlds.enqueue(Codec.world(s));
        }
    }

    private boolean trackable(Entity e) {
        return !(e instanceof Player) && !cfg.ignoredEntities.contains(e.getType()) && isTracked(e.getWorld());
    }

    private boolean nearAnyPlayer(Entity e, List<Player> players, double r2) {
        Location el = e.getLocation();
        for (Player p : players) {
            if (p.getLocation().distanceSquared(el) <= r2) return true;
        }
        return false;
    }

    private EntitySample makeEntitySample(Entity e) {
        Location l = e.getLocation();
        double health = e instanceof LivingEntity le ? le.getHealth()
                : e instanceof ExperienceOrb orb ? orb.getExperience() : -1;
        String name = e.customName() == null ? "" : GsonComponentSerializer.gson().serialize(e.customName());
        byte[] item = null;
        if (e instanceof Item it) {
            try {
                item = ItemStack.serializeItemsAsBytes(new ItemStack[]{it.getItemStack()});
            } catch (Exception ignored) {
                // keep null
            }
        }
        return new EntitySample(tick, e.getUniqueId(), e.getType().name(), e.getWorld().getName(),
                l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(), health, name, item);
    }

    private boolean sameState(EntitySample a, EntitySample b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z()
                && a.yaw() == b.yaw() && a.pitch() == b.pitch() && a.health() == b.health();
    }

    private void sampleEntities() {
        double r = cfg.entRadius;
        double r2 = r * r;
        for (World w : Bukkit.getWorlds()) {
            if (!isTracked(w)) continue;
            List<Player> players = w.getPlayers();
            if (r > 0 && players.isEmpty()) continue;
            for (Entity e : w.getEntities()) {
                if (!trackable(e) || !e.isValid()) continue;
                if (r > 0 && !nearAnyPlayer(e, players, r2)) continue;
                EntitySample s = makeEntitySample(e);
                EntitySample prev = lastEntity.get(s.uuid());
                if (prev != null && sameState(prev, s)) continue;
                lastEntity.put(s.uuid(), s);
                EntityTrack t = data.entities.computeIfAbsent(s.uuid(), k -> new EntityTrack(k, s.type(), tick));
                t.samples.add(s);
                wEntities.enqueue(Codec.entitySample(s));
            }
        }
    }

    public void entitySpawned(Entity e) {
        if (!running || !cfg.entitiesEnabled || !trackable(e)) return;
        if (data.entities.containsKey(e.getUniqueId())) return;
        if (cfg.entRadius > 0) {
            List<Player> players = e.getWorld().getPlayers();
            if (!nearAnyPlayer(e, players, (double) cfg.entRadius * cfg.entRadius)) return;
        }
        EntitySample s = makeEntitySample(e);
        EntityTrack t = new EntityTrack(s.uuid(), s.type(), tick);
        t.born = true;
        t.samples.add(s);
        data.entities.put(s.uuid(), t);
        lastEntity.put(s.uuid(), s);
        wEntities.enqueue(Codec.entityBorn(tick, s.uuid(), s.type()));
        wEntities.enqueue(Codec.entitySample(s));
    }

    public void entityRemoved(Entity e) {
        if (!running) return;
        EntityTrack t = data.entities.get(e.getUniqueId());
        if (t == null || t.removedTick >= 0) return;
        t.removedTick = tick;
        lastEntity.remove(e.getUniqueId());
        wEntities.enqueue(Codec.entityRemoved(tick, e.getUniqueId()));
    }

    // ----------------------------------------------------------------- blocks

    private BlockKey key(Block b) {
        return new BlockKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    private void mark(Block b, boolean items, BlockSnap assumedBefore) {
        if (!running || !cfg.blocksEnabled) return;
        if (!isTracked(b.getWorld())) return;
        BlockKey k = key(b);
        if (pending.containsKey(k)) return;
        boolean withItems = items && cfg.trackContainers;
        BlockSnap before = assumedBefore != null ? assumedBefore : BlockSnap.capture(b, withItems, cfg.trackSigns);
        if (before == null) return;
        pending.put(k, new Pending(before, withItems));
    }

    /** Block + container contents/sign text, captured now (before the change happens). */
    public void markFull(Block b) { mark(b, true, null); }

    /** Block data (and signs) only; used for neighbours that may get updated. */
    public void markLight(Block b) { mark(b, false, null); }

    /** For events that fire after the change: we know what was there before. */
    public void markBefore(Block b, BlockSnap before) { mark(b, false, before); }

    public void markLightAround(Block b) {
        if (!cfg.markNeighbors) return;
        for (BlockFace f : FACES) markLight(b.getRelative(f));
    }

    public void markAround(Block b) {
        markFull(b);
        markLightAround(b);
    }

    /** Called one tick later: compares with the "before" captured by mark(). */
    private void flushPending() {
        if (pending.isEmpty()) return;
        List<Map.Entry<BlockKey, Pending>> list = new ArrayList<>(pending.entrySet());
        pending.clear();
        for (Map.Entry<BlockKey, Pending> en : list) {
            BlockKey k = en.getKey();
            World w = Bukkit.getWorld(k.world());
            if (w == null) continue;
            Pending p = en.getValue();
            BlockSnap after = BlockSnap.capture(w.getBlockAt(k.x(), k.y(), k.z()), p.items(), cfg.trackSigns);
            if (after == null || p.before().sameAs(after)) continue;
            addChange(k, p.before(), after);
        }
    }

    private void addChange(BlockKey k, BlockSnap before, BlockSnap after) {
        addChangeAt(tick, k, before, after);
    }

    private void addChangeAt(int atTick, BlockKey k, BlockSnap before, BlockSnap after) {
        BlockChange c = new BlockChange(atTick, k.world(), k.x(), k.y(), k.z(), before, after);
        data.blocks.add(c);
        wBlocks.enqueue(Codec.block(c));
        recent.put(k, new Recent(atTick, after.data()));
    }

    /** Thread-safe: called from the chunk scanner (async) and from WorldEdit threads. */
    public void pushExternal(ExternalChange c) {
        if (running) external.add(c);
    }

    private void drainExternal() {
        ExternalChange c;
        while ((c = external.poll()) != null) {
            World w = Bukkit.getWorld(c.world());
            if (w == null || !isTracked(w)) continue;
            BlockKey k = new BlockKey(c.world(), c.x(), c.y(), c.z());
            Recent r = recent.get(k);
            String before = c.before();
            if (!c.exact() && r != null) {
                if (r.after().equals(c.after())) continue; // already recorded through an event
                before = r.after();
            }
            if (before.equals(c.after())) continue;
            addChangeAt(c.tick() >= 0 ? c.tick() : tick, k, new BlockSnap(before, null), new BlockSnap(c.after(), null));
        }
    }

    public void containerOpened(UUID player, List<Block> blocks) {
        if (!running || !cfg.blocksEnabled || !cfg.trackContainers) return;
        Map<BlockKey, BlockSnap> snaps = new LinkedHashMap<>();
        for (Block b : blocks) {
            if (!isTracked(b.getWorld())) continue;
            BlockSnap s = BlockSnap.capture(b, true, cfg.trackSigns);
            if (s != null) snaps.put(key(b), s);
        }
        if (!snaps.isEmpty()) openContainers.put(player, snaps);
    }

    public void containerClosed(UUID player) {
        Map<BlockKey, BlockSnap> snaps = openContainers.remove(player);
        if (snaps == null || !running) return;
        for (Map.Entry<BlockKey, BlockSnap> en : snaps.entrySet()) {
            BlockKey k = en.getKey();
            World w = Bukkit.getWorld(k.world());
            if (w == null) continue;
            BlockSnap after = BlockSnap.capture(w.getBlockAt(k.x(), k.y(), k.z()), true, cfg.trackSigns);
            if (after != null && !en.getValue().sameAs(after)) addChange(k, en.getValue(), after);
        }
    }
}
