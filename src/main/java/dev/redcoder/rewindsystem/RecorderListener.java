package dev.redcoder.rewindsystem;

import dev.redcoder.rewindsystem.model.BlockSnap;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.block.DoubleChest;

import java.util.ArrayList;
import java.util.List;

/**
 * Feeds the active recording. For block changes we capture the state BEFORE the change
 * (most events fire before it happens) and compare with the real state one tick later.
 */
public final class RecorderListener implements Listener {
    private final RewindSystemPlugin plugin;
    private final Settings cfg;

    public RecorderListener(RewindSystemPlugin plugin) {
        this.plugin = plugin;
        this.cfg = plugin.settings();
    }

    private RecordingSession s() {
        return plugin.isRewinding() ? null : plugin.active();
    }

    // ---------------------------------------------------------------- players

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evBreak) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evPlace) return;
        if (e instanceof BlockMultiPlaceEvent mp) {
            for (BlockState st : mp.getReplacedBlockStates()) {
                s.markBefore(st.getBlock(), BlockSnap.of(st.getBlockData()));
            }
        }
        Block placed = e.getBlockPlaced();
        s.markBefore(placed, BlockSnap.of(e.getBlockReplacedState().getBlockData()));
        Block second = secondHalf(placed);
        if (second != null) s.markBefore(second, BlockSnap.AIR);
    }

    private Block secondHalf(Block b) {
        BlockData d = b.getBlockData();
        if (d instanceof Bed bed) {
            return bed.getPart() == Bed.Part.FOOT
                    ? b.getRelative(bed.getFacing())
                    : b.getRelative(bed.getFacing().getOppositeFace());
        }
        if (d instanceof Door door) {
            return door.getHalf() == Bisected.Half.BOTTOM ? b.getRelative(BlockFace.UP) : b.getRelative(BlockFace.DOWN);
        }
        if (d instanceof Bisected bis && isTallPlant(b.getType())) {
            return bis.getHalf() == Bisected.Half.BOTTOM ? b.getRelative(BlockFace.UP) : b.getRelative(BlockFace.DOWN);
        }
        return null;
    }

    private boolean isTallPlant(Material m) {
        return switch (m) {
            case SUNFLOWER, LILAC, ROSE_BUSH, PEONY, PITCHER_PLANT,
                 TALL_GRASS, LARGE_FERN, TALL_SEAGRASS -> true;
            default -> false;
        };
    }

    /** Fires BEFORE a block is placed / used, so neighbours still have their old state. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evInteractions) return;
        Block c = e.getClickedBlock();
        if (c == null) return;
        s.markFull(c);
        s.markLightAround(c);
        if (e.getAction() != org.bukkit.event.block.Action.PHYSICAL) {
            Block rel = c.getRelative(e.getBlockFace());
            s.markLight(rel);
            s.markLightAround(rel);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evInteractions) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evInteractions) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHarvest(PlayerHarvestBlockEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evInteractions) return;
        s.markAround(e.getHarvestedBlock());
    }

    // ------------------------------------------------------------- explosions

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evExplosions) return;
        for (Block b : e.blockList()) s.markFull(b);
        for (Block b : e.blockList()) s.markLightAround(b);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evExplosions) return;
        s.markFull(e.getBlock());
        for (Block b : e.blockList()) s.markFull(b);
        for (Block b : e.blockList()) s.markLightAround(b);
    }

    // ------------------------------------------------------------------- fire

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evFire) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evFire) return;
        s.markAround(e.getBlock());
    }

    // ------------------------------------------------------ growth / decay / form

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        growth(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent e) {
        growth(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        RecordingSession s = s();
        if (s == null || !(cfg.evGrowth || cfg.evFire)) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        growth(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent e) {
        growth(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMoisture(MoistureChangeEvent e) {
        growth(e.getBlock());
    }

    private void growth(Block b) {
        RecordingSession s = s();
        if (s == null || !cfg.evGrowth) return;
        s.markAround(b);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evGrowth) return;
        for (BlockState st : e.getBlocks()) s.markFull(st.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evGrowth) return;
        for (BlockState st : e.getBlocks()) s.markFull(st.getBlock());
    }

    // ----------------------------------------------------------------- fluids

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evFluids) return;
        s.markFull(e.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFluidLevel(FluidLevelChangeEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evFluids) return;
        s.markFull(e.getBlock());
    }

    // ----------------------------------------------------------------- pistons

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        piston(e.getBlock(), e.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        piston(e.getBlock(), e.getBlocks());
    }

    private void piston(Block pistonBlock, List<Block> moved) {
        RecordingSession s = s();
        if (s == null || !cfg.evPistons) return;
        s.markFull(pistonBlock);
        for (Block b : moved) s.markFull(b);
        s.markLightAround(pistonBlock);
        for (Block b : moved) s.markLightAround(b);
    }

    // ------------------------------------------------------------ other blocks

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evEntityChanges) return;
        s.markAround(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evOther) return;
        if (e.getBlock().getBlockData() instanceof Directional d) {
            s.markAround(e.getBlock().getRelative(d.getFacing()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSponge(SpongeAbsorbEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evOther) return;
        for (BlockState st : e.getBlocks()) s.markFull(st.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCauldron(CauldronLevelChangeEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.evOther) return;
        s.markFull(e.getBlock());
    }

    // -------------------------------------------------------------- containers

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent e) {
        RecordingSession s = s();
        if (s == null || !cfg.trackContainers) return;
        List<Block> blocks = containerBlocks(e.getInventory());
        if (!blocks.isEmpty()) s.containerOpened(e.getPlayer().getUniqueId(), blocks);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent e) {
        RecordingSession s = s();
        if (s == null) return;
        s.containerClosed(e.getPlayer().getUniqueId());
    }

    private List<Block> containerBlocks(Inventory inv) {
        List<Block> out = new ArrayList<>();
        InventoryHolder holder = inv.getHolder(false);
        if (holder instanceof DoubleChest dc) {
            addBlock(out, dc.getLeftSide());
            addBlock(out, dc.getRightSide());
        } else {
            addBlock(out, holder);
        }
        return out;
    }

    private void addBlock(List<Block> out, InventoryHolder holder) {
        if (holder instanceof BlockState bs) out.add(bs.getBlock());
    }

    // --------------------------------------------------------------- commands

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent e) {
        RecordingSession s = s();
        if (s != null) s.recordCommand(e.getPlayer().getName(), true, e.getMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsoleCommand(ServerCommandEvent e) {
        RecordingSession s = s();
        if (s != null) s.recordCommand(e.getSender().getName(), false, e.getCommand());
    }

    // ------------------------------------------------------------ join / quit

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        RecordingSession s = s();
        if (s != null) s.playerJoined(p);
        // if the world was rewound while he was offline, give him his rewound state now
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !plugin.isRewinding()) plugin.engine().applyPending(p);
        }, 5L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        RecordingSession s = s();
        if (s != null) s.playerLeft(e.getPlayer());
    }

    // ----------------------------------------------------------------- entities

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntitySpawn(EntitySpawnEvent e) {
        RecordingSession s = s();
        if (s == null) return;
        s.entitySpawned(e.getEntity());
    }

    // ItemSpawnEvent and CreatureSpawnEvent have their own handler lists, so the generic
    // EntitySpawnEvent handler above never receives them: register them explicitly.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent e) {
        RecordingSession s = s();
        if (s == null) return;
        s.entitySpawned(e.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        RecordingSession s = s();
        if (s == null) return;
        s.entitySpawned(e.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityRemove(EntityRemoveEvent e) {
        RecordingSession s = s();
        if (s == null) return;
        String cause = e.getCause().name();
        if (cause.equals("UNLOAD") || cause.equals("PLAYER_QUIT")) return;
        s.entityRemoved(e.getEntity());
    }
}
