package dev.redcoder.rewindsystem;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import com.sk89q.worldedit.world.block.BlockStateHolder;

/**
 * Records every block WorldEdit (or FAWE, best effort) changes: exact before/after,
 * independent of how far from the players the edit is. Only loaded when WorldEdit is installed.
 */
final class WorldEditHook {
    private final RewindSystemPlugin plugin;

    WorldEditHook(RewindSystemPlugin plugin) {
        this.plugin = plugin;
    }

    void register() {
        WorldEdit.getInstance().getEventBus().register(this);
    }

    void unregister() {
        WorldEdit.getInstance().getEventBus().unregister(this);
    }

    @Subscribe
    public void onEdit(EditSessionEvent event) {
        if (event.getStage() != EditSession.Stage.BEFORE_CHANGE) return;
        RecordingSession session = plugin.active();
        if (session == null || plugin.isRewinding() || !plugin.settings().hookWorldEdit) return;
        com.sk89q.worldedit.world.World weWorld = event.getWorld();
        if (weWorld == null) return;
        event.setExtent(new RecordingExtent(event.getExtent(), session, weWorld.getName()));
    }

    private static final class RecordingExtent extends AbstractDelegateExtent {
        private final RecordingSession session;
        private final String world;

        RecordingExtent(Extent extent, RecordingSession session, String world) {
            super(extent);
            this.session = session;
            this.world = world;
        }

        @Override
        public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 location, T block) throws WorldEditException {
            String before = null;
            String after = null;
            try {
                com.sk89q.worldedit.world.block.BlockState old = getExtent().getBlock(location);
                before = BukkitAdapter.adapt(old).getAsString();
                after = BukkitAdapter.adapt(block).getAsString();
            } catch (Throwable ignored) {
                // could not read the old block: just don't record this one
            }
            boolean changed = super.setBlock(location, block);
            if (changed && before != null && after != null && !before.equals(after)) {
                session.pushExternal(new RecordingSession.ExternalChange(world,
                        location.x(), location.y(), location.z(), before, after, -1, true));
            }
            return changed;
        }
    }
}
