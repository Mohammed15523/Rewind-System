package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.model.Cut;
import dev.redcoder.rewindsystem.model.SessionData;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

import static dev.redcoder.rewindsystem.Messages.p;
import static dev.redcoder.rewindsystem.Messages.u;

/** /startrecording, /stoprecording and /cut */
public final class RecordCommands implements CommandExecutor, TabCompleter {
    private final RewindSystemPlugin plugin;

    public RecordCommands(RewindSystemPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "startrecording" -> start(sender, args);
            case "stoprecording" -> stop(sender);
            case "cut" -> cut(sender, args);
            default -> { }
        }
        return true;
    }

    private void start(CommandSender sender, String[] args) {
        Messages m = plugin.messages();
        Settings cfg = plugin.settings();
        if (!sender.hasPermission("rewindsystem.record")) {
            m.send(sender, "no-permission");
            return;
        }
        if (plugin.active() != null) {
            m.send(sender, "already-recording", u("session", plugin.active().data.name));
            return;
        }
        if (plugin.engine().isBusy()) {
            m.send(sender, "rewind-busy");
            return;
        }
        String raw = args.length > 0 ? args[0] : cfg.defaultName;
        String name = plugin.storage().sanitize(raw);
        if (name == null) {
            m.send(sender, "invalid-name", p("max", cfg.maxNameLength));
            return;
        }
        File folder = plugin.storage().allocate(name);
        if (folder == null) {
            m.send(sender, "session-exists", u("session", name));
            return;
        }
        RecordingSession session = new RecordingSession(plugin, folder.getName(), folder);
        try {
            session.start();
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not start recording: " + ex.getMessage());
            m.send(sender, "start-error", u("error", String.valueOf(ex.getMessage())));
            return;
        }
        plugin.setActive(session);
        m.send(sender, "recording-started", u("session", folder.getName()),
                u("path", "RewindSystem/sessions/" + folder.getName()));
    }

    private void stop(CommandSender sender) {
        Messages m = plugin.messages();
        if (!sender.hasPermission("rewindsystem.record")) {
            m.send(sender, "no-permission");
            return;
        }
        if (plugin.active() == null) {
            m.send(sender, "not-recording");
            return;
        }
        SessionData d = plugin.stopRecording();
        m.send(sender, "recording-stopped", u("session", d.name), p("duration", TimeUtil.format(d.endTick)),
                p("blocks", d.blocks.size()), p("cuts", d.cuts.size()),
                u("path", "RewindSystem/sessions/" + d.name));
    }

    private void cut(CommandSender sender, String[] args) {
        Messages m = plugin.messages();
        Settings cfg = plugin.settings();
        if (!sender.hasPermission("rewindsystem.cut")) {
            m.send(sender, "no-permission");
            return;
        }
        RecordingSession s = plugin.active();
        if (s == null) {
            m.send(sender, "not-recording");
            return;
        }
        Cut c = s.addCut(args.length > 0 ? String.join(" ", args) : null, sender);
        var id = p("id", c.id());
        var label = u("label", c.label());
        var time = p("time", TimeUtil.format(c.tick()));
        var author = u("author", c.author());

        if (cfg.cutBroadcast) {
            for (Player pl : Bukkit.getOnlinePlayers()) {
                m.send(pl, "cut-broadcast", id, label, time, author);
                if (cfg.cutTitle) {
                    pl.showTitle(Title.title(m.get("cut-title", id, label), m.get("cut-subtitle", id, label)));
                }
                if (cfg.cutSound != null && !cfg.cutSound.isEmpty()) {
                    pl.playSound(pl.getLocation(), cfg.cutSound, 1f, 1.2f);
                }
            }
            if (!(sender instanceof Player)) m.send(sender, "cut-created", id, label, time);
        } else {
            m.send(sender, "cut-created", id, label, time);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of();
    }
}
