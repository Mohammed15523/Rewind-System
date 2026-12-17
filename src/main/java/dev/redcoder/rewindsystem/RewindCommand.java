package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.io.SessionStorage.SessionInfo;
import dev.redcoder.rewindsystem.model.Cut;
import dev.redcoder.rewindsystem.model.SessionData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.text.SimpleDateFormat;
import java.util.*;

import static dev.redcoder.rewindsystem.Messages.p;
import static dev.redcoder.rewindsystem.Messages.u;

/** /rewind [list|sessions|go|time|confirm|delete|reload|help] */
public final class RewindCommand implements CommandExecutor, TabCompleter {
    private record PendingRewind(SessionData data, int tick, long expires) {}

    private static final List<String> SUBS = List.of("list", "sessions", "go", "time", "confirm", "delete", "reload", "help");

    private final RewindSystemPlugin plugin;
    private final Map<String, PendingRewind> pending = new HashMap<>();

    public RewindCommand(RewindSystemPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        Messages m = plugin.messages();
        if (!sender.hasPermission("rewindsystem.rewind")) {
            m.send(sender, "no-permission");
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> list(sender, args.length > 1 ? args[1] : null);
            case "sessions" -> sessions(sender);
            case "go" -> go(sender, args);
            case "time" -> time(sender, args);
            case "confirm" -> confirm(sender);
            case "delete" -> delete(sender, args);
            case "reload" -> reload(sender);
            case "help" -> m.send(sender, "help");
            default -> list(sender, args[0]); // /rewind <session>
        }
        return true;
    }

    // ------------------------------------------------------------------- list

    private void list(CommandSender sender, String sessionName) {
        plugin.withSession(sender, sessionName, d -> sendList(sender, d));
    }

    private String marker(SessionData d, int tick) {
        return d.playhead == tick ? plugin.messages().raw("list-here") : "";
    }

    private void sendList(CommandSender sender, SessionData d) {
        Messages m = plugin.messages();
        RecordingSession live = plugin.active();
        boolean recording = live != null && live.data == d;
        m.send(sender, "list-header", u("session", d.name), p("duration", TimeUtil.format(d.endTick)),
                p("cuts", d.cuts.size()), p("here", TimeUtil.format(d.playhead)),
                p("state", m.raw(recording ? "state-recording" : "state-saved")));
        m.send(sender, "list-start", p("session", d.name), p("time", TimeUtil.format(0)), p("marker", marker(d, 0)));
        for (Cut c : d.cuts) {
            m.send(sender, "list-cut", p("id", c.id()), u("label", c.label()), u("author", c.author()),
                    p("time", TimeUtil.format(c.tick())), p("session", d.name), p("marker", marker(d, c.tick())));
        }
        m.send(sender, "list-end", p("session", d.name), p("time", TimeUtil.format(d.endTick)),
                p("marker", marker(d, d.endTick)));
        m.send(sender, "list-footer", p("session", d.name));
    }

    private void sessions(CommandSender sender) {
        Messages m = plugin.messages();
        List<SessionInfo> infos = new ArrayList<>();
        for (String n : plugin.storage().listSessions()) {
            SessionInfo i = plugin.storage().readInfo(n);
            if (i != null) infos.add(i);
        }
        if (infos.isEmpty()) {
            m.send(sender, "sessions-empty");
            return;
        }
        infos.sort(Comparator.comparingLong(SessionInfo::startedAt).reversed());
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm");
        m.send(sender, "sessions-header", p("count", infos.size()));
        for (SessionInfo i : infos) {
            m.send(sender, "sessions-entry", p("session", i.name()), p("duration", TimeUtil.format(i.endTick())),
                    p("cuts", i.cuts()), p("date", fmt.format(new Date(i.startedAt()))));
        }
    }

    // -------------------------------------------------------------------- go

    /** /rewind go <start|end|cutId> [session] */
    private void go(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.messages().send(sender, "usage-go");
            return;
        }
        String which = args[1];
        plugin.withSession(sender, args.length > 2 ? args[2] : null, d -> {
            Integer tick = resolveMoment(d, which);
            if (tick == null) {
                plugin.messages().send(sender, "unknown-moment", u("value", which));
                return;
            }
            request(sender, d, tick);
        });
    }

    private Integer resolveMoment(SessionData d, String which) {
        String w = which.toLowerCase(Locale.ROOT);
        if (w.equals("start") || w.equals("0")) return 0;
        if (w.equals("end")) return d.endTick;
        try {
            int id = Integer.parseInt(w);
            for (Cut c : d.cuts) if (c.id() == id) return c.tick();
        } catch (NumberFormatException ignored) {
            // not a number
        }
        return null;
    }

    /** /rewind time <1m30s|01:30|90> [session] */
    private void time(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.messages().send(sender, "usage-time");
            return;
        }
        String raw = args[1];
        plugin.withSession(sender, args.length > 2 ? args[2] : null, d -> {
            Integer tick = TimeUtil.parse(raw, d.endTick);
            if (tick == null) {
                plugin.messages().send(sender, "invalid-time", u("value", raw));
                return;
            }
            if (tick > d.endTick) tick = d.endTick;
            request(sender, d, tick);
        });
    }

    private String key(CommandSender s) {
        return s.getName();
    }

    private void request(CommandSender sender, SessionData d, int tick) {
        Settings cfg = plugin.settings();
        if (cfg.rewindConfirm) {
            pending.put(key(sender), new PendingRewind(d, tick, System.currentTimeMillis() + cfg.confirmTimeout * 1000L));
            plugin.messages().send(sender, "rewind-confirm", u("session", d.name), p("time", TimeUtil.format(tick)),
                    p("seconds", cfg.confirmTimeout));
        } else {
            plugin.engine().goTo(sender, d, tick);
        }
    }

    private void confirm(CommandSender sender) {
        PendingRewind pr = pending.remove(key(sender));
        if (pr == null || pr.expires() < System.currentTimeMillis()) {
            plugin.messages().send(sender, "nothing-to-confirm");
            return;
        }
        plugin.engine().goTo(sender, pr.data(), pr.tick());
    }

    // ------------------------------------------------------------------ admin

    private void delete(CommandSender sender, String[] args) {
        Messages m = plugin.messages();
        if (!sender.hasPermission("rewindsystem.admin")) {
            m.send(sender, "no-permission");
            return;
        }
        if (args.length < 2) {
            m.send(sender, "usage-delete");
            return;
        }
        String name = plugin.storage().findExisting(args[1]);
        if (name == null) {
            m.send(sender, "session-not-found", u("session", args[1]));
            return;
        }
        if (plugin.active() != null && plugin.active().data.name.equalsIgnoreCase(name)) {
            m.send(sender, "delete-active");
            return;
        }
        if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
            m.send(sender, "delete-confirm", p("session", name));
            return;
        }
        plugin.clearCache(name);
        if (plugin.storage().delete(name)) m.send(sender, "deleted", u("session", name));
        else m.send(sender, "delete-failed", u("session", name));
    }

    private void reload(CommandSender sender) {
        if (!sender.hasPermission("rewindsystem.admin")) {
            plugin.messages().send(sender, "no-permission");
            return;
        }
        plugin.reloadAll();
        plugin.messages().send(sender, "reloaded");
    }

    // -------------------------------------------------------------------- tab

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("rewindsystem.rewind")) return List.of();
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(SUBS);
            out.addAll(plugin.storage().listSessions());
        } else if (args.length == 2) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "go" -> out.addAll(List.of("start", "end", "1", "2", "3"));
                case "time" -> out.addAll(List.of("30s", "1m", "5m", "01:30"));
                case "list", "delete" -> out.addAll(plugin.storage().listSessions());
                default -> { }
            }
        } else if (args.length == 3) {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "go", "time" -> out.addAll(plugin.storage().listSessions());
                case "delete" -> out.add("confirm");
                default -> { }
            }
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
