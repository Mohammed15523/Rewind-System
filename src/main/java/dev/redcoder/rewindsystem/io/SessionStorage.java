package dev.redcoder.rewindsystem.io;

import dev.redcoder.rewindsystem.RewindSystemPlugin;
import dev.redcoder.rewindsystem.model.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class SessionStorage {
    public record SessionInfo(String name, long startedAt, int endTick, boolean ended, int cuts) {}

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9_\\-]+");
    private final RewindSystemPlugin plugin;

    public SessionStorage(RewindSystemPlugin plugin) {
        this.plugin = plugin;
    }

    /** plugins/RewindSystem/sessions */
    public File sessionsDir() {
        return new File(plugin.getDataFolder(), "sessions");
    }

    public String sanitize(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.length() > plugin.settings().maxNameLength || !VALID.matcher(s).matches()) return null;
        return s;
    }

    /** Folder for a new session, or null if the name is taken and duplicates are refused. */
    public File allocate(String name) {
        File dir = sessionsDir();
        dir.mkdirs();
        File f = new File(dir, name);
        if (!f.exists()) return f;
        switch (plugin.settings().duplicateHandling) {
            case "REFUSE":
                return null;
            case "TIMESTAMP": {
                String ts = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
                File t = new File(dir, name + "_" + ts);
                int i = 2;
                while (t.exists()) t = new File(dir, name + "_" + ts + "_" + i++);
                return t;
            }
            default: {
                int i = 2;
                File t;
                do {
                    t = new File(dir, name + "_" + i++);
                } while (t.exists());
                return t;
            }
        }
    }

    public List<String> listSessions() {
        List<String> out = new ArrayList<>();
        File[] dirs = sessionsDir().listFiles(File::isDirectory);
        if (dirs == null) return out;
        for (File d : dirs) {
            if (new File(d, "session.yml").exists()) out.add(d.getName());
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public String findExisting(String name) {
        for (String s : listSessions()) {
            if (s.equalsIgnoreCase(name)) return s;
        }
        return null;
    }

    public SessionInfo readInfo(String name) {
        File meta = new File(new File(sessionsDir(), name), "session.yml");
        if (!meta.exists()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(meta);
        ConfigurationSection cs = y.getConfigurationSection("cuts");
        return new SessionInfo(name, y.getLong("started-at"), y.getInt("end-tick"),
                y.getBoolean("ended", false), cs == null ? 0 : cs.getKeys(false).size());
    }

    public String latestSession() {
        String best = null;
        long bestTime = Long.MIN_VALUE;
        for (String n : listSessions()) {
            SessionInfo i = readInfo(n);
            if (i != null && i.startedAt() >= bestTime) {
                bestTime = i.startedAt();
                best = n;
            }
        }
        return best;
    }

    public void saveMeta(SessionData d) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("name", d.name);
        y.set("format", 3);
        y.set("server-version", Bukkit.getVersion());
        y.set("started-at", d.startedAt);
        y.set("ended-at", d.endedAt);
        y.set("end-tick", d.endTick);
        y.set("playhead", d.playhead);
        y.set("ended", d.ended);
        for (Cut c : d.cuts) {
            String p = "cuts." + c.id();
            y.set(p + ".tick", c.tick());
            y.set(p + ".label", c.label());
            y.set(p + ".author", c.author());
            y.set(p + ".real-time", c.realTime());
            y.set(p + ".world", c.world());
            y.set(p + ".x", c.x());
            y.set(p + ".y", c.y());
            y.set(p + ".z", c.z());
        }
        try {
            d.folder.mkdirs();
            y.save(new File(d.folder, "session.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save session.yml for " + d.name + ": " + e.getMessage());
        }
    }

    /** Loads a whole session from disk (call async for big sessions). */
    public SessionData load(String name) {
        File folder = new File(sessionsDir(), name);
        File meta = new File(folder, "session.yml");
        if (!meta.exists()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(meta);
        SessionData d = new SessionData(name, folder);
        d.startedAt = y.getLong("started-at");
        d.endedAt = y.getLong("ended-at");
        d.endTick = y.getInt("end-tick");
        d.ended = y.getBoolean("ended", false);
        int playhead = y.getInt("playhead", d.endTick);
        final int format = y.getInt("format", 1);

        ConfigurationSection cs = y.getConfigurationSection("cuts");
        if (cs != null) {
            for (String key : cs.getKeys(false)) {
                try {
                    int id = Integer.parseInt(key);
                    ConfigurationSection c = cs.getConfigurationSection(key);
                    if (c == null) continue;
                    d.cuts.add(new Cut(id, c.getInt("tick"), c.getString("label", "Cut " + id),
                            c.getString("author", "?"), c.getLong("real-time"), c.getString("world", ""),
                            c.getDouble("x"), c.getDouble("y"), c.getDouble("z")));
                } catch (NumberFormatException ignored) {
                    // skip garbage keys
                }
            }
            d.cuts.sort(Comparator.comparingInt(Cut::id));
        }

        var log = plugin.getLogger();
        Codec.readAll(new File(folder, "blocks.dat.gz"), log, in -> d.blocks.add(Codec.readBlock(in)));
        d.blocks.sort(Comparator.comparingInt(BlockChange::tick));
        Codec.readAll(new File(folder, "players.dat.gz"), log, in -> {
            PlayerSample s = Codec.readPlayer(in, format);
            d.players.computeIfAbsent(s.uuid(), k -> new ArrayList<>()).add(s);
        });
        Codec.readAll(new File(folder, "world.dat.gz"), log, in -> {
            WorldSample s = Codec.readWorld(in);
            d.worlds.computeIfAbsent(s.world(), k -> new ArrayList<>()).add(s);
        });
        Codec.readAll(new File(folder, "entities.dat.gz"), log, in -> Codec.readEntityRecord(in, d.entities));
        Codec.readAll(new File(folder, "events.dat.gz"), log, in -> Codec.readEvent(in, d.presence, d.commands));
        d.presence.sort(Comparator.comparingInt(PresenceEvent::tick));
        d.commands.sort(Comparator.comparingInt(CommandEntry::tick));

        // a crashed session never wrote its final end tick: derive it from the data
        int max = d.endTick;
        if (!d.blocks.isEmpty()) max = Math.max(max, d.blocks.get(d.blocks.size() - 1).tick());
        for (List<PlayerSample> l : d.players.values()) max = Math.max(max, l.get(l.size() - 1).tick());
        for (List<WorldSample> l : d.worlds.values()) max = Math.max(max, l.get(l.size() - 1).tick());
        for (Cut c : d.cuts) max = Math.max(max, c.tick());
        d.endTick = max;
        d.playhead = d.ended ? Math.min(playhead, d.endTick) : d.endTick;
        return d;
    }

    public boolean delete(String name) {
        Path root = new File(sessionsDir(), name).toPath();
        if (!Files.exists(root)) return false;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Could not delete session " + name + ": " + e.getMessage());
            return false;
        }
    }
}
