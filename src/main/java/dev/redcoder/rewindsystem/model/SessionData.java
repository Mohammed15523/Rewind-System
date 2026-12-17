package dev.redcoder.rewindsystem.model;

import java.io.File;
import java.util.*;

/** In-memory timeline of one session. */
public final class SessionData {
    public final String name;
    public final File folder;
    public long startedAt;
    public long endedAt;
    public int endTick;
    /** The tick the world is currently at (end of the session until a rewind moves it). */
    public int playhead;
    public boolean ended;
    /** Bukkit.getCurrentTick() when recording started (-1 if loaded from disk). Used to age-check items. */
    public int serverTickStart = -1;

    public final List<Cut> cuts = new ArrayList<>();
    public final List<PresenceEvent> presence = new ArrayList<>();
    public final List<CommandEntry> commands = new ArrayList<>();
    public final List<BlockChange> blocks = new ArrayList<>();
    public final Map<UUID, List<PlayerSample>> players = new HashMap<>();
    public final Map<String, List<WorldSample>> worlds = new HashMap<>();
    public final Map<UUID, EntityTrack> entities = new HashMap<>();
    /** recorded entity uuid -> uuid of the entity we respawned for it while rewinding. */
    public final Map<UUID, UUID> respawned = new HashMap<>();

    public SessionData(String name, File folder) {
        this.name = name;
        this.folder = folder;
    }
}
