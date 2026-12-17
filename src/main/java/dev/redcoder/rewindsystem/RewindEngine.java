package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.io.EffectCodec;
import dev.redcoder.rewindsystem.model.*;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;
import java.util.logging.Level;

import static dev.redcoder.rewindsystem.Messages.p;
import static dev.redcoder.rewindsystem.Messages.u;

/**
 * Moves the world to any tick of a session. Going back undoes block changes (newest first),
 * going forward again redoes them, so you can jump between moments freely.
 */
public final class RewindEngine {
    private final RewindSystemPlugin plugin;
    private boolean busy;

    public RewindEngine(RewindSystemPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isBusy() {
        return busy;
    }

    public void goTo(CommandSender sender, SessionData data, int target) {
        Settings cfg = plugin.settings();
        Messages m = plugin.messages();

        if (busy) {
            m.send(sender, "rewind-busy");
            return;
        }
        if (plugin.active() != null) {
            if (!cfg.stopRecordingBeforeRewind) {
                m.send(sender, "rewind-while-recording");
                return;
            }
            SessionData stopped = plugin.stopRecording();
            if (stopped != null) m.send(sender, "recording-stopped-for-rewind", u("session", stopped.name));
        }

        final int from = data.playhead;
        final int to = Math.max(0, Math.min(target, data.endTick));
        final boolean undo = to < from;

        List<BlockChange> ops = new ArrayList<>();
        if (cfg.rBlocks && to != from) {
            int lo = Timeline.firstIndexAfter(data.blocks, Math.min(from, to));
            int hi = Timeline.firstIndexAfter(data.blocks, Math.max(from, to));
            ops.addAll(data.blocks.subList(lo, hi));
            if (undo) Collections.reverse(ops);
        }

        busy = true;
        plugin.setRewinding(true);
        m.send(sender, "rewind-started", u("session", data.name), p("time", TimeUtil.format(to)), p("blocks", ops.size()));

        final int perTick = cfg.blocksPerTick;
        new BukkitRunnable() {
            int i = 0, applied = 0, skipped = 0;

            @Override
            public void run() {
                try {
                    int n = 0;
                    while (i < ops.size() && n < perTick) {
                        if (applyBlock(ops.get(i), undo)) applied++;
                        else skipped++;
                        i++;
                        n++;
                    }
                    if (i >= ops.size()) {
                        cancel();
                        finish(sender, data, to, applied, skipped);
                    }
                } catch (Throwable t) {
                    cancel();
                    busy = false;
                    plugin.setRewinding(false);
                    plugin.getLogger().log(Level.SEVERE, "Rewind failed", t);
                    m.send(sender, "rewind-failed");
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private boolean applyBlock(BlockChange c, boolean undo) {
        World w = Bukkit.getWorld(c.world());
        if (w == null) return false;
        if (!plugin.settings().loadChunks && !w.isChunkLoaded(c.x() >> 4, c.z() >> 4)) return false;
        Block b = w.getBlockAt(c.x(), c.y(), c.z());
        BlockSnap.apply(b, undo ? c.before() : c.after());
        return true;
    }

    private void finish(CommandSender sender, SessionData data, int to, int applied, int skipped) {
        Settings cfg = plugin.settings();
        int entities = 0, players = 0;
        try {
            if (cfg.rEnvironment) restoreEnvironment(data, to);
            if (cfg.rEntities) entities = restoreEntities(data, to);
            players = restorePlayers(data, to);
            data.playhead = to;
            plugin.storage().saveMeta(data);
        } catch (Throwable t) {
            plugin.getLogger().log(Level.SEVERE, "Rewind finalisation failed", t);
        } finally {
            plugin.setRewinding(false);
            busy = false;
        }
        plugin.messages().send(sender, "rewind-done", u("session", data.name), p("time", TimeUtil.format(to)),
                p("blocks", applied), p("skipped", skipped), p("players", players), p("entities", entities));
    }

    // ---------------------------------------------------------------- players

    public record PendingRestore(PlayerSample sample, byte[] inventory, int tick) {}
    private record FakeState(PlayerSample sample, byte[] inv) {}

    /** Real players who were offline during a rewind: restored when they join again (kept in memory). */
    private final Map<UUID, PendingRestore> offline = new HashMap<>();

    private static byte[] inventoryAtOrBefore(List<PlayerSample> list, int idx) {
        for (int i = idx; i >= 0; i--) {
            byte[] inv = list.get(i).inventory();
            if (inv != null) return inv;
        }
        return null;
    }

    private int restorePlayers(SessionData d, int t) {
        Settings cfg = plugin.settings();
        offline.clear();
        int count = 0;
        Map<String, FakeState> fakes = new HashMap<>();
        Set<String> lateFakes = new HashSet<>();

        for (Map.Entry<UUID, List<PlayerSample>> en : d.players.entrySet()) {
            List<PlayerSample> list = en.getValue();
            if (list.isEmpty()) continue;
            int idx = Timeline.indexAtOrBefore(list, t, PlayerSample::tick);
            if (idx < 0) {
                if (list.get(0).has(PlayerSample.FAKE)) lateFakes.add(list.get(0).name().toLowerCase(Locale.ROOT));
                continue;
            }
            PlayerSample s = list.get(idx);
            byte[] inv = inventoryAtOrBefore(list, idx);

            if (s.has(PlayerSample.FAKE) && cfg.fakeEnabled) {
                String key = s.name().toLowerCase(Locale.ROOT);
                FakeState cur = fakes.get(key);
                if (cur == null || s.tick() >= cur.sample().tick()) fakes.put(key, new FakeState(s, inv));
                continue;
            }

            Player pl = Bukkit.getPlayer(en.getKey());
            if (pl != null) {
                applyPlayer(pl, s, inv, t);
                count++;
            } else if (cfg.rOffline) {
                offline.put(en.getKey(), new PendingRestore(s, inv, t));
            }
        }
        if (cfg.fakeEnabled) count += restoreFakePlayers(d, t, fakes, lateFakes);
        return count;
    }

    public void applyPending(Player pl) {
        PendingRestore pr = offline.remove(pl.getUniqueId());
        if (pr == null) return;
        applyPlayer(pl, pr.sample(), pr.inventory(), pr.tick());
        plugin.messages().send(pl, "offline-restored");
    }

    // ------------------------------------------------------------ fake players

    private int restoreFakePlayers(SessionData d, int t, Map<String, FakeState> fakes, Set<String> late) {
        Settings cfg = plugin.settings();
        int count = 0;
        for (FakeState fs : fakes.values()) {
            PlayerSample s = fs.sample();
            Player online = Bukkit.getPlayerExact(s.name());
            if (presentAt(d, s.name(), t)) {
                if (online != null) {
                    applyPlayer(online, s, fs.inv(), t);
                    count++;
                } else {
                    spawnBot(d, s, fs.inv(), t);
                }
            } else if (online != null && plugin.isFakePlayer(online)) {
                runConsole(cfg.fakeDespawnCommand, s); // it was not there at that moment
            }
        }
        for (String name : late) {
            if (fakes.containsKey(name)) continue;
            Player online = Bukkit.getPlayerExact(name);
            if (online != null && plugin.isFakePlayer(online)) {
                runConsole(cfg.fakeDespawnCommand, new PlayerSample(0, online.getUniqueId(), online.getName(),
                        online.getWorld().getName(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null));
            }
        }
        return count;
    }

    /** Was this player online at that moment? (join/quit log; no event = there since the start) */
    private boolean presentAt(SessionData d, String name, int t) {
        Boolean state = null;
        for (PresenceEvent ev : d.presence) {
            if (ev.tick() > t) break;
            if (ev.name().equalsIgnoreCase(name)) state = ev.join();
        }
        return state == null || state;
    }

    private String fill(String template, PlayerSample s) {
        return template.replace("{name}", s.name())
                .replace("{world}", s.world())
                .replace("{x}", String.valueOf((int) Math.floor(s.x())))
                .replace("{y}", String.valueOf((int) Math.floor(s.y())))
                .replace("{z}", String.valueOf((int) Math.floor(s.z())));
    }

    private void runConsole(String template, PlayerSample s) {
        if (template == null || template.isBlank()) return;
        String cmd = fill(template, s);
        plugin.getLogger().info("Fake player command: /" + cmd);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
    }

    private void spawnBot(SessionData d, PlayerSample s, byte[] inv, int t) {
        Settings cfg = plugin.settings();
        runConsole(cfg.fakeSpawnCommand, s);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player bot = Bukkit.getPlayerExact(s.name());
            if (bot == null) {
                plugin.getLogger().warning("Fake player " + s.name() + " did not appear after the spawn command; "
                        + "check fake-players.spawn-command in config.yml");
                return;
            }
            applyPlayer(bot, s, inv, t);
            if (cfg.fakeReplay) replayAction(d, s.name(), t);
        }, cfg.fakeSettleTicks);
    }

    /** Re-runs the last action command (follow, mine, attack...) that was active for this bot at that moment. */
    private void replayAction(SessionData d, String name, int t) {
        Settings cfg = plugin.settings();
        CommandEntry last = null;
        for (CommandEntry c : d.commands) {
            if (c.tick() > t) break;
            String[] tok = c.line().trim().split("\\s+");
            if (tok.length < 2) continue;
            String sub = tok[1].toLowerCase(Locale.ROOT);
            boolean mine = false;
            for (int i = 2; i < tok.length; i++) {
                if (tok[i].equalsIgnoreCase(name) || tok[i].equalsIgnoreCase("all")) {
                    mine = true;
                    break;
                }
            }
            if (!mine) continue;
            if (cfg.fakeRemoveSubs.contains(sub) || cfg.fakeStopSubs.contains(sub)) last = null;
            else if (cfg.fakeActionSubs.contains(sub)) last = c;
        }
        if (last == null) return;
        CommandSender sender = Bukkit.getConsoleSender();
        if (last.player()) {
            Player who = Bukkit.getPlayerExact(last.sender());
            if (who != null) sender = who;
        }
        plugin.getLogger().info("Replaying bot action for " + name + ": /" + last.line());
        Bukkit.dispatchCommand(sender, last.line());
    }

    // ------------------------------------------------------------ apply state

    private void applyPlayer(Player pl, PlayerSample s, byte[] inv, int t) {
        Settings cfg = plugin.settings();
        if (cfg.rPlayerLocation) {
            World w = Bukkit.getWorld(s.world());
            if (w != null) pl.teleport(new Location(w, s.x(), s.y(), s.z(), s.yaw(), s.pitch()));
        }
        if (cfg.rPlayerHealth && s.health() > 0) {
            try {
                pl.setHealth(s.health());
            } catch (IllegalArgumentException ignored) {
                // max health changed since
            }
        }
        if (cfg.rPlayerFood) pl.setFoodLevel(s.food());
        if (cfg.rPlayerXp && s.level() >= 0) {
            pl.setLevel(s.level());
            pl.setExp(Math.max(0f, Math.min(0.9999f, s.exp())));
        }
        if (cfg.rPlayerEffects) {
            for (PotionEffect pe : new ArrayList<>(pl.getActivePotionEffects())) pl.removePotionEffect(pe.getType());
            for (PotionEffect pe : EffectCodec.decode(s.effects(), Math.max(0, t - s.tick()))) pl.addPotionEffect(pe);
        }
        if (cfg.rPlayerActions) {
            pl.setSneaking(s.has(PlayerSample.SNEAKING));
            pl.setSprinting(s.has(PlayerSample.SPRINTING));
        }
        if (cfg.rPlayerGameMode) {
            GameMode[] modes = GameMode.values();
            if (s.gameMode() >= 0 && s.gameMode() < modes.length) pl.setGameMode(modes[s.gameMode()]);
        }
        if (cfg.rPlayerInventory && inv != null) {
            try {
                pl.getInventory().setContents(ItemStack.deserializeItemsFromBytes(inv));
            } catch (Exception ex) {
                plugin.getLogger().warning("Could not restore inventory of " + pl.getName() + ": " + ex.getMessage());
            }
        }
        if (cfg.rPlayerHeldSlot && s.heldSlot() >= 0 && s.heldSlot() <= 8) {
            pl.getInventory().setHeldItemSlot(s.heldSlot());
        }
    }

    // ------------------------------------------------------------ environment

    private void restoreEnvironment(SessionData d, int t) {
        for (Map.Entry<String, List<WorldSample>> en : d.worlds.entrySet()) {
            World w = Bukkit.getWorld(en.getKey());
            if (w == null) continue;
            int idx = Timeline.indexAtOrBefore(en.getValue(), t, WorldSample::tick);
            if (idx < 0) continue;
            WorldSample s = en.getValue().get(idx);
            w.setFullTime(s.fullTime());
            w.setStorm(s.storm());
            w.setThundering(s.thunder());
            w.setWeatherDuration(Math.max(1, s.weatherDuration()));
            w.setThunderDuration(Math.max(1, s.thunderDuration()));
        }
    }

    // --------------------------------------------------------------- entities

    private int restoreEntities(SessionData d, int t) {
        int count = 0;
        for (EntityTrack tr : d.entities.values()) {
            if (!tr.born && t < tr.firstTick) continue; // never observed before that: leave it alone
            boolean aliveAtT = tr.firstTick <= t && (tr.removedTick < 0 || tr.removedTick > t);
            if (!tr.born && t >= tr.firstTick) aliveAtT = tr.removedTick < 0 || tr.removedTick > t;

            UUID currentId = d.respawned.getOrDefault(tr.uuid, tr.uuid);
            Entity live = Bukkit.getEntity(currentId);
            if (live != null && !live.isValid()) live = null;

            try {
                if (aliveAtT) {
                    int idx = Timeline.indexAtOrBefore(tr.samples, t, EntitySample::tick);
                    if (idx < 0) continue;
                    EntitySample s = tr.samples.get(idx);
                    if (live != null) {
                        restoreExisting(live, s);
                        count++;
                    } else if (tr.removedTick > t) {
                        Entity ne = respawn(s);
                        if (ne != null) {
                            d.respawned.put(tr.uuid, ne.getUniqueId());
                            count++;
                        }
                    }
                } else if (live != null && !(live instanceof Player)) {
                    live.remove();
                    count++;
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Could not restore entity " + tr.type + ": " + ex.getMessage());
            }
        }
        count += sweepNewItems(d, t);
        return count;
    }

    /**
     * Safety net: dropped items / XP orbs that appeared after the target moment but were not
     * tracked (e.g. spawned outside the radius) are removed using their age.
     */
    private int sweepNewItems(SessionData d, int t) {
        if (d.serverTickStart < 0) return 0;
        Settings cfg = plugin.settings();
        Set<UUID> known = new HashSet<>(d.entities.keySet());
        known.addAll(d.respawned.values());
        int removed = 0;
        for (String wn : d.worlds.keySet()) {
            World w = Bukkit.getWorld(wn);
            if (w == null) continue;
            for (Entity e : w.getEntities()) {
                if (!(e instanceof Item || e instanceof ExperienceOrb)) continue;
                if (cfg.ignoredEntities.contains(e.getType()) || known.contains(e.getUniqueId())) continue;
                int spawnedAt = Bukkit.getCurrentTick() - e.getTicksLived() - d.serverTickStart;
                if (spawnedAt > t) {
                    e.remove();
                    removed++;
                }
            }
        }
        return removed;
    }

    private void restoreExisting(Entity e, EntitySample s) {
        World w = Bukkit.getWorld(s.world());
        if (w == null) return;
        e.teleport(new Location(w, s.x(), s.y(), s.z(), s.yaw(), s.pitch()));
        if (e instanceof LivingEntity le && s.health() > 0) {
            try {
                le.setHealth(s.health());
            } catch (IllegalArgumentException ignored) {
                // out of range
            }
        }
    }

    private Entity respawn(EntitySample s) {
        World w = Bukkit.getWorld(s.world());
        if (w == null) return null;
        Location loc = new Location(w, s.x(), s.y(), s.z(), s.yaw(), s.pitch());
        Entity ne = null;
        if (s.item() != null) {
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(s.item());
            if (items.length > 0) ne = w.dropItem(loc, items[0]);
        } else {
            EntityType type;
            try {
                type = EntityType.valueOf(s.type());
            } catch (IllegalArgumentException ex) {
                return null;
            }
            if (!type.isSpawnable() || type == EntityType.PLAYER) return null;
            ne = w.spawnEntity(loc, type);
        }
        if (ne == null) return null;
        if (s.nameJson() != null && !s.nameJson().isEmpty()) {
            ne.customName(GsonComponentSerializer.gson().deserialize(s.nameJson()));
        }
        if (ne instanceof ExperienceOrb orb && s.health() > 0) {
            orb.setExperience((int) s.health());
        }
        if (ne instanceof LivingEntity le && s.health() > 0) {
            try {
                le.setHealth(s.health());
            } catch (IllegalArgumentException ignored) {
                // out of range
            }
        }
        return ne;
    }
}
