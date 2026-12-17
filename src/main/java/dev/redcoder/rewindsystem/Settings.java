package dev.redcoder.rewindsystem;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.EntityType;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Typed, cached view of config.yml. */
public final class Settings {
    private final RewindSystemPlugin plugin;

    public int autosaveSeconds;
    public String worldMode;
    public Set<String> worldList = new HashSet<>();

    public String defaultName;
    public String duplicateHandling;
    public int maxNameLength;
    public int maxDurationMinutes;
    public int maxBlockChanges;

    public boolean playersEnabled;
    public int playersInterval;
    public boolean invEnabled;
    public int invInterval;
    public Set<String> ignoredPlayers = new HashSet<>();

    public boolean blocksEnabled, markNeighbors, trackContainers, trackSigns;
    public boolean evBreak, evPlace, evExplosions, evFluids, evFire, evGrowth, evPistons,
            evEntityChanges, evInteractions, evOther;

    public boolean entitiesEnabled;
    public int entInterval;
    public int entRadius;
    public Set<EntityType> ignoredEntities = new HashSet<>();

    public boolean scanEnabled;
    public int scanInterval, scanRadius, scanChunksPerRun, scanVertical;
    public boolean hookWorldEdit;

    public boolean fakeEnabled, fakeDetectNoAddress, fakeReplay;
    public Set<String> fakeNames = new HashSet<>();
    public Set<String> fakeLabels = new HashSet<>();
    public Set<String> fakeActionSubs = new HashSet<>();
    public Set<String> fakeStopSubs = new HashSet<>();
    public Set<String> fakeRemoveSubs = new HashSet<>();
    public String fakeSpawnCommand, fakeDespawnCommand;
    public int fakeSettleTicks;

    public boolean rPlayerEffects, rPlayerActions;

    public boolean envEnabled;
    public int envInterval;

    public boolean cutBroadcast, cutTitle, cutForceSnapshot;
    public String cutSound;

    public boolean rewindConfirm;
    public int confirmTimeout;
    public int blocksPerTick;
    public boolean loadChunks;
    public boolean stopRecordingBeforeRewind;
    public boolean rBlocks, rPlayerLocation, rPlayerHealth, rPlayerFood, rPlayerInventory,
            rPlayerGameMode, rPlayerXp, rPlayerHeldSlot, rOffline, rEntities, rEnvironment;

    public Settings(RewindSystemPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    private static Set<String> lower(List<String> in) {
        Set<String> out = new HashSet<>();
        for (String s : in) out.add(s.toLowerCase(Locale.ROOT));
        return out;
    }

    public void reload() {
        FileConfiguration c = plugin.getConfig();

        autosaveSeconds = Math.max(1, c.getInt("general.autosave-interval-seconds", 10));
        worldMode = c.getString("worlds.mode", "ALL").toUpperCase(Locale.ROOT);
        worldList = lower(c.getStringList("worlds.list"));

        defaultName = c.getString("sessions.default-name", "recording");
        duplicateHandling = c.getString("sessions.duplicate-handling", "INCREMENT").toUpperCase(Locale.ROOT);
        maxNameLength = Math.max(1, c.getInt("sessions.max-name-length", 32));
        maxDurationMinutes = c.getInt("sessions.limits.max-duration-minutes", 0);
        maxBlockChanges = c.getInt("sessions.limits.max-block-changes", 5_000_000);

        playersEnabled = c.getBoolean("recording.players.enabled", true);
        playersInterval = Math.max(1, c.getInt("recording.players.interval-ticks", 2));
        invEnabled = c.getBoolean("recording.players.inventory.enabled", true);
        invInterval = Math.max(1, c.getInt("recording.players.inventory.interval-ticks", 200));
        ignoredPlayers = lower(c.getStringList("recording.players.ignored-players"));

        blocksEnabled = c.getBoolean("recording.blocks.enabled", true);
        markNeighbors = c.getBoolean("recording.blocks.track-neighbors", true);
        trackContainers = c.getBoolean("recording.blocks.track-containers", true);
        trackSigns = c.getBoolean("recording.blocks.track-signs", true);
        evBreak = c.getBoolean("recording.blocks.events.break", true);
        evPlace = c.getBoolean("recording.blocks.events.place", true);
        evExplosions = c.getBoolean("recording.blocks.events.explosions", true);
        evFluids = c.getBoolean("recording.blocks.events.fluids", true);
        evFire = c.getBoolean("recording.blocks.events.fire", true);
        evGrowth = c.getBoolean("recording.blocks.events.growth-and-decay", true);
        evPistons = c.getBoolean("recording.blocks.events.pistons", true);
        evEntityChanges = c.getBoolean("recording.blocks.events.entity-changes", true);
        evInteractions = c.getBoolean("recording.blocks.events.interactions", true);
        evOther = c.getBoolean("recording.blocks.events.other", true);

        entitiesEnabled = c.getBoolean("recording.entities.enabled", true);
        entInterval = Math.max(1, c.getInt("recording.entities.interval-ticks", 10));
        entRadius = c.getInt("recording.entities.radius", 64);
        ignoredEntities = new HashSet<>();
        for (String s : c.getStringList("recording.entities.ignored-types")) {
            try {
                ignoredEntities.add(EntityType.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ex) {
                // type does not exist on this server version: ignore it
            }
        }
        if (!c.getBoolean("recording.entities.track-items", true)) {
            try {
                ignoredEntities.add(EntityType.valueOf("ITEM"));
            } catch (IllegalArgumentException ignored) {
                // nothing to do
            }
        }

        if (c.getBoolean("recording.entities.track-xp-orbs", true)) {
            try {
                ignoredEntities.remove(EntityType.valueOf("EXPERIENCE_ORB"));
            } catch (IllegalArgumentException ignored) {
                // nothing to do
            }
        }

        scanEnabled = c.getBoolean("recording.blocks.external-changes.scan.enabled", true);
        scanInterval = Math.max(1, c.getInt("recording.blocks.external-changes.scan.interval-ticks", 20));
        scanRadius = Math.max(1, Math.min(10, c.getInt("recording.blocks.external-changes.scan.radius-chunks", 3)));
        scanChunksPerRun = Math.max(1, c.getInt("recording.blocks.external-changes.scan.chunks-per-run", 16));
        scanVertical = Math.max(0, c.getInt("recording.blocks.external-changes.scan.vertical-range", 64));
        hookWorldEdit = c.getBoolean("recording.blocks.external-changes.worldedit-hook", true);

        fakeEnabled = c.getBoolean("fake-players.enabled", true);
        fakeDetectNoAddress = c.getBoolean("fake-players.detect-no-address", true);
        fakeNames = lower(c.getStringList("fake-players.names"));
        fakeLabels = lower(c.getStringList("fake-players.command-labels"));
        if (fakeLabels.isEmpty()) fakeLabels = lower(List.of("fpp", "fp", "fakeplayer"));
        fakeSpawnCommand = c.getString("fake-players.spawn-command", "fpp spawn 1 {world} {x} {y} {z} --name {name}");
        fakeDespawnCommand = c.getString("fake-players.despawn-command", "fpp despawn {name}");
        fakeSettleTicks = Math.max(1, c.getInt("fake-players.settle-ticks", 40));
        fakeReplay = c.getBoolean("fake-players.replay-actions", true);
        fakeActionSubs = lower(c.getStringList("fake-players.action-subcommands"));
        fakeStopSubs = lower(c.getStringList("fake-players.stop-subcommands"));
        fakeRemoveSubs = lower(c.getStringList("fake-players.remove-subcommands"));

        envEnabled = c.getBoolean("recording.environment.enabled", true);
        envInterval = Math.max(1, c.getInt("recording.environment.interval-ticks", 20));

        cutBroadcast = c.getBoolean("cut.broadcast", true);
        cutTitle = c.getBoolean("cut.title", true);
        cutSound = c.getString("cut.sound", "entity.experience_orb.pickup");
        cutForceSnapshot = c.getBoolean("cut.force-snapshot", true);

        rewindConfirm = c.getBoolean("rewind.confirm", true);
        confirmTimeout = Math.max(5, c.getInt("rewind.confirm-timeout-seconds", 30));
        blocksPerTick = Math.max(1, c.getInt("rewind.blocks-per-tick", 3000));
        loadChunks = c.getBoolean("rewind.load-chunks", true);
        stopRecordingBeforeRewind = c.getBoolean("rewind.stop-recording-before-rewind", true);
        rBlocks = c.getBoolean("rewind.restore.blocks", true);
        rPlayerLocation = c.getBoolean("rewind.restore.players.location", true);
        rPlayerHealth = c.getBoolean("rewind.restore.players.health", true);
        rPlayerFood = c.getBoolean("rewind.restore.players.food", true);
        rPlayerInventory = c.getBoolean("rewind.restore.players.inventory", true);
        rPlayerGameMode = c.getBoolean("rewind.restore.players.game-mode", false);
        rOffline = c.getBoolean("rewind.restore.offline-players", true);
        rPlayerXp = c.getBoolean("rewind.restore.players.xp", true);
        rPlayerEffects = c.getBoolean("rewind.restore.players.effects", true);
        rPlayerActions = c.getBoolean("rewind.restore.players.sneak-sprint", true);
        rPlayerHeldSlot = c.getBoolean("rewind.restore.players.held-slot", true);
        rEntities = c.getBoolean("rewind.restore.entities", true);
        rEnvironment = c.getBoolean("rewind.restore.time-and-weather", true);
    }
}
