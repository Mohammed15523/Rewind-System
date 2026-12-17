package dev.redcoder.rewindsystem.model;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.List;

/**
 * State of one block: its block data string plus optional extra data
 * (container contents or sign text).
 */
public record BlockSnap(String data, byte[] extra) {

    public static final BlockSnap AIR = new BlockSnap("minecraft:air", null);
    private static final byte KIND_CONTAINER = 1;
    private static final byte KIND_SIGN = 2;

    public static BlockSnap of(BlockData data) {
        return new BlockSnap(data.getAsString(), null);
    }

    public boolean sameAs(BlockSnap o) {
        return o != null && data.equals(o.data) && Arrays.equals(extra, o.extra);
    }

    /** Returns null if the chunk is not loaded. */
    public static BlockSnap capture(Block b, boolean items, boolean signs) {
        World w = b.getWorld();
        if (!w.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)) return null;
        BlockData bd = b.getBlockData();
        byte[] extra = null;
        if ((items || signs) && !bd.getMaterial().isAir()) {
            BlockState probe = b.getState(false);
            if (items && probe instanceof Container) extra = encodeContainer(b);
            else if (signs && probe instanceof Sign) extra = encodeSign(b);
        }
        return new BlockSnap(bd.getAsString(), extra);
    }

    public static void apply(Block b, BlockSnap s) {
        BlockData bd;
        try {
            bd = Bukkit.createBlockData(s.data());
        } catch (IllegalArgumentException ex) {
            return;
        }
        b.setBlockData(bd, false);
        if (s.extra() != null) applyExtra(b, s.extra());
    }

    // ---------------------------------------------------------------- encode

    private static byte[] encodeContainer(Block b) {
        try {
            if (!(b.getState() instanceof Container c)) return null;
            ItemStack[] raw = c.getSnapshotInventory().getContents();
            ItemStack[] clean = new ItemStack[raw.length];
            for (int i = 0; i < raw.length; i++) {
                clean[i] = raw[i] == null ? new ItemStack(Material.AIR) : raw[i];
            }
            byte[] items = ItemStack.serializeItemsAsBytes(clean);
            byte[] out = new byte[items.length + 1];
            out[0] = KIND_CONTAINER;
            System.arraycopy(items, 0, out, 1, items.length);
            return out;
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] encodeSign(Block b) {
        try {
            if (!(b.getState() instanceof Sign sign)) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(bo);
            o.writeByte(KIND_SIGN);
            for (Side side : Side.values()) {
                SignSide ss = sign.getSide(side);
                List<Component> lines = ss.lines();
                for (int i = 0; i < 4; i++) {
                    Component line = i < lines.size() ? lines.get(i) : Component.empty();
                    o.writeUTF(GsonComponentSerializer.gson().serialize(line));
                }
                o.writeBoolean(ss.isGlowingText());
                DyeColor color = ss.getColor();
                o.writeUTF(color == null ? "" : color.name());
            }
            o.writeBoolean(sign.isWaxed());
            o.flush();
            return bo.toByteArray();
        } catch (Exception ex) {
            return null;
        }
    }

    // ----------------------------------------------------------------- apply

    private static void applyExtra(Block b, byte[] extra) {
        if (extra.length == 0) return;
        try {
            switch (extra[0]) {
                case KIND_CONTAINER -> {
                    ItemStack[] items = ItemStack.deserializeItemsFromBytes(Arrays.copyOfRange(extra, 1, extra.length));
                    BlockState st = b.getState();
                    if (st instanceof Container c) {
                        c.getSnapshotInventory().setContents(items);
                        st.update(true, false);
                    }
                }
                case KIND_SIGN -> {
                    DataInputStream in = new DataInputStream(new ByteArrayInputStream(extra, 1, extra.length - 1));
                    BlockState st = b.getState();
                    if (!(st instanceof Sign sign)) return;
                    for (Side side : Side.values()) {
                        SignSide ss = sign.getSide(side);
                        for (int i = 0; i < 4; i++) {
                            ss.line(i, GsonComponentSerializer.gson().deserialize(in.readUTF()));
                        }
                        ss.setGlowingText(in.readBoolean());
                        String color = in.readUTF();
                        if (!color.isEmpty()) ss.setColor(DyeColor.valueOf(color));
                    }
                    sign.setWaxed(in.readBoolean());
                    sign.update(true, false);
                }
                default -> { }
            }
        } catch (Exception ignored) {
            // best effort: the block itself was already restored
        }
    }
}
