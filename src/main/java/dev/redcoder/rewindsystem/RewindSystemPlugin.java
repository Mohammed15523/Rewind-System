package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.io.SessionStorage;
import dev.redcoder.rewindsystem.model.SessionData;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.function.Consumer;

public final class RewindSystemPlugin extends JavaPlugin {
    private Settings settings;
    private Messages messages;
    private SessionStorage storage;
    private RewindEngine engine;
    private volatile RecordingSession active;
    private SessionData cached;
    private volatile boolean rewinding;
    private Runnable worldEditUnhook;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "messages.yml").exists()) saveResource("messages.yml", false);

        settings = new Settings(this);
        messages = new Messages(this);
        storage = new SessionStorage(this);
        engine = new RewindEngine(this);
        storage.sessionsDir().mkdirs();

        getServer().getPluginManager().registerEvents(new RecorderListener(this), this);

        RecordCommands rec = new RecordCommands(this);
        for (String n : new String[]{"startrecording", "stoprecording", "cut"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(rec);
                pc.setTabCompleter(rec);
            }
        }
        RewindCommand rw = new RewindCommand(this);
        PluginCommand pc = getCommand("rewind");
        if (pc != null) {
            pc.setExecutor(rw);
            pc.setTabCompleter(rw);
        }
        hookWorldEdit();
        getLogger().info("RewindSystem enabled. Sessions are saved in " + storage.sessionsDir().getPath());
    }

    @Override
    public void onDisable() {
        if (active != null) stopRecording();
        if (worldEditUnhook != null) {
            try {
                worldEditUnhook.run();
            } catch (Throwable ignored) {
                // WorldEdit may already be gone
            }
        }
    }

    private void hookWorldEdit() {
        if (!settings.hookWorldEdit) return;
        boolean present = getServer().getPluginManager().isPluginEnabled("WorldEdit")
                || getServer().getPluginManager().isPluginEnabled("FastAsyncWorldEdit");
        if (!present) return;
        try {
            WorldEditHook hook = new WorldEditHook(this);
            hook.register();
            worldEditUnhook = hook::unregister;
            getLogger().info("WorldEdit detected: its block changes will be recorded.");
        } catch (Throwable t) {
            getLogger().warning("Could not hook into WorldEdit: " + t);
        }
    }

    /** Fake players (bots from FPP-like plugins): listed names, or players without a network address. */
    public boolean isFakePlayer(Player p) {
        if (!settings.fakeEnabled) return false;
        if (settings.fakeNames.contains(p.getName().toLowerCase(java.util.Locale.ROOT))) return true;
        return settings.fakeDetectNoAddress && p.getAddress() == null;
    }

    public void reloadAll() {
        reloadConfig();
        settings.reload();
        messages.reload();
    }

    // ---------------------------------------------------------------- state

    public Settings settings() { return settings; }
    public Messages messages() { return messages; }
    public SessionStorage storage() { return storage; }
    public RewindEngine engine() { return engine; }
    public RecordingSession active() { return active; }
    public void setActive(RecordingSession s) { this.active = s; }
    public boolean isRewinding() { return rewinding; }
    public void setRewinding(boolean b) { this.rewinding = b; }

    /** Stops the running recording and keeps its data in memory for an instant /rewind. */
    public SessionData stopRecording() {
        RecordingSession s = active;
        if (s == null) return null;
        active = null;
        s.stop();
        cached = s.data;
        return s.data;
    }

    /** Called by the recording itself when a limit is reached. */
    public void autoStop(String reason) {
        RecordingSession s = active;
        if (s == null) return;
        String name = s.data.name;
        stopRecording();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("rewindsystem.record")) {
                messages.send(p, "recording-auto-stopped", Messages.u("session", name), Messages.u("reason", reason));
            }
        }
        getLogger().info("Recording " + name + " stopped automatically: " + reason);
    }

    /**
     * Gives the callback the requested session (null = the active one, else the last one used,
     * else the newest on disk). Sessions on disk are loaded asynchronously.
     */
    public void withSession(CommandSender sender, String requested, Consumer<SessionData> callback) {
        if (active != null && (requested == null || requested.equalsIgnoreCase(active.data.name))) {
            callback.accept(active.data);
            return;
        }
        String name = requested;
        if (name == null) {
            name = cached != null ? cached.name : storage.latestSession();
            if (name == null) {
                messages.send(sender, "no-sessions");
                return;
            }
        }
        if (cached != null && cached.name.equalsIgnoreCase(name)) {
            callback.accept(cached);
            return;
        }
        final String safe = storage.findExisting(name);
        if (safe == null) {
            messages.send(sender, "session-not-found", Messages.u("session", name));
            return;
        }
        messages.send(sender, "session-loading", Messages.u("session", safe));
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            SessionData loaded = storage.load(safe);
            getServer().getScheduler().runTask(this, () -> {
                if (loaded == null) {
                    messages.send(sender, "session-not-found", Messages.u("session", safe));
                } else {
                    cached = loaded;
                    callback.accept(loaded);
                }
            });
        });
    }

    public void clearCache(String name) {
        if (cached != null && cached.name.equalsIgnoreCase(name)) cached = null;
    }
}
