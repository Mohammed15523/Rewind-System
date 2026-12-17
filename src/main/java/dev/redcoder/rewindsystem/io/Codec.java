package dev.redcoder.rewindsystem.io;

import dev.redcoder.rewindsystem.model.*;

import java.io.*;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

/** Binary encoding of all record types. */
public final class Codec {
    private Codec() {}

    public static final byte ENT_SAMPLE = 0;
    public static final byte ENT_REMOVED = 1;
    public static final byte ENT_BORN = 2;

    @FunctionalInterface
    public interface RecordWriter {
        void write(DataOutputStream o) throws IOException;
    }

    @FunctionalInterface
    public interface RecordReader {
        void read(DataInputStream i) throws IOException;
    }

    private static byte[] enc(RecordWriter w) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(192);
        try (DataOutputStream o = new DataOutputStream(bo)) {
            w.write(o);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bo.toByteArray();
    }

    private static void writeBytes(DataOutputStream o, byte[] b) throws IOException {
        if (b == null) {
            o.writeInt(-1);
        } else {
            o.writeInt(b.length);
            o.write(b);
        }
    }

    private static byte[] readBytes(DataInputStream i) throws IOException {
        int n = i.readInt();
        if (n < 0) return null;
        byte[] b = new byte[n];
        i.readFully(b);
        return b;
    }

    private static void writeUuid(DataOutputStream o, UUID id) throws IOException {
        o.writeLong(id.getMostSignificantBits());
        o.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream i) throws IOException {
        return new UUID(i.readLong(), i.readLong());
    }

    private static void writeSnap(DataOutputStream o, BlockSnap s) throws IOException {
        o.writeUTF(s.data());
        writeBytes(o, s.extra());
    }

    private static BlockSnap readSnap(DataInputStream i) throws IOException {
        String data = i.readUTF();
        return new BlockSnap(data, readBytes(i));
    }

    // ----------------------------------------------------------------- blocks

    public static byte[] block(BlockChange c) {
        return enc(o -> {
            o.writeInt(c.tick());
            o.writeUTF(c.world());
            o.writeInt(c.x());
            o.writeInt(c.y());
            o.writeInt(c.z());
            writeSnap(o, c.before());
            writeSnap(o, c.after());
        });
    }

    public static BlockChange readBlock(DataInputStream i) throws IOException {
        int tick = i.readInt();
        String world = i.readUTF();
        int x = i.readInt();
        int y = i.readInt();
        int z = i.readInt();
        BlockSnap before = readSnap(i);
        BlockSnap after = readSnap(i);
        return new BlockChange(tick, world, x, y, z, before, after);
    }

    // ---------------------------------------------------------------- players

    public static byte[] player(PlayerSample s) {
        return enc(o -> {
            o.writeInt(s.tick());
            writeUuid(o, s.uuid());
            o.writeUTF(s.name());
            o.writeUTF(s.world());
            o.writeDouble(s.x());
            o.writeDouble(s.y());
            o.writeDouble(s.z());
            o.writeFloat(s.yaw());
            o.writeFloat(s.pitch());
            o.writeDouble(s.health());
            o.writeInt(s.food());
            o.writeInt(s.gameMode());
            o.writeInt(s.level());
            o.writeFloat(s.exp());
            o.writeInt(s.heldSlot());
            o.writeInt(s.flags());
            writeBytes(o, s.effects());
            writeBytes(o, s.inventory());
        });
    }

    /** format 1 = old sessions without XP / held slot. */
    public static PlayerSample readPlayer(DataInputStream i, int format) throws IOException {
        int tick = i.readInt();
        UUID id = readUuid(i);
        String name = i.readUTF();
        String world = i.readUTF();
        double x = i.readDouble();
        double y = i.readDouble();
        double z = i.readDouble();
        float yaw = i.readFloat();
        float pitch = i.readFloat();
        double health = i.readDouble();
        int food = i.readInt();
        int gm = i.readInt();
        int level = -1;
        float exp = -1;
        int held = -1;
        int flags = 0;
        byte[] effects = null;
        if (format >= 2) {
            level = i.readInt();
            exp = i.readFloat();
            held = i.readInt();
        }
        if (format >= 3) {
            flags = i.readInt();
            effects = readBytes(i);
        }
        byte[] inv = readBytes(i);
        return new PlayerSample(tick, id, name, world, x, y, z, yaw, pitch, health, food, gm,
                level, exp, held, flags, effects, inv);
    }

    // ------------------------------------------------------------------ world

    public static byte[] world(WorldSample s) {
        return enc(o -> {
            o.writeInt(s.tick());
            o.writeUTF(s.world());
            o.writeLong(s.fullTime());
            o.writeBoolean(s.storm());
            o.writeBoolean(s.thunder());
            o.writeInt(s.weatherDuration());
            o.writeInt(s.thunderDuration());
        });
    }

    public static WorldSample readWorld(DataInputStream i) throws IOException {
        int tick = i.readInt();
        String world = i.readUTF();
        long time = i.readLong();
        boolean storm = i.readBoolean();
        boolean thunder = i.readBoolean();
        int wd = i.readInt();
        int td = i.readInt();
        return new WorldSample(tick, world, time, storm, thunder, wd, td);
    }

    // --------------------------------------------------------------- entities

    public static byte[] entitySample(EntitySample s) {
        return enc(o -> {
            o.writeByte(ENT_SAMPLE);
            o.writeInt(s.tick());
            writeUuid(o, s.uuid());
            o.writeUTF(s.type());
            o.writeUTF(s.world());
            o.writeDouble(s.x());
            o.writeDouble(s.y());
            o.writeDouble(s.z());
            o.writeFloat(s.yaw());
            o.writeFloat(s.pitch());
            o.writeDouble(s.health());
            o.writeUTF(s.nameJson() == null ? "" : s.nameJson());
            writeBytes(o, s.item());
        });
    }

    public static byte[] entityRemoved(int tick, UUID id) {
        return enc(o -> {
            o.writeByte(ENT_REMOVED);
            o.writeInt(tick);
            writeUuid(o, id);
        });
    }

    public static byte[] entityBorn(int tick, UUID id, String type) {
        return enc(o -> {
            o.writeByte(ENT_BORN);
            o.writeInt(tick);
            writeUuid(o, id);
            o.writeUTF(type);
        });
    }

    public static void readEntityRecord(DataInputStream i, Map<UUID, EntityTrack> map) throws IOException {
        byte kind = i.readByte();
        int tick = i.readInt();
        UUID id = readUuid(i);
        switch (kind) {
            case ENT_SAMPLE -> {
                String type = i.readUTF();
                String world = i.readUTF();
                double x = i.readDouble();
                double y = i.readDouble();
                double z = i.readDouble();
                float yaw = i.readFloat();
                float pitch = i.readFloat();
                double health = i.readDouble();
                String name = i.readUTF();
                byte[] item = readBytes(i);
                EntitySample s = new EntitySample(tick, id, type, world, x, y, z, yaw, pitch, health, name, item);
                EntityTrack t = map.computeIfAbsent(id, k -> new EntityTrack(k, type, tick));
                t.samples.add(s);
            }
            case ENT_REMOVED -> {
                EntityTrack t = map.get(id);
                if (t != null) t.removedTick = tick;
            }
            case ENT_BORN -> {
                String type = i.readUTF();
                EntityTrack t = map.computeIfAbsent(id, k -> new EntityTrack(k, type, tick));
                t.born = true;
            }
            default -> throw new IOException("Unknown entity record kind " + kind);
        }
    }

    // ----------------------------------------------------------------- events

    public static final byte EV_JOIN = 0;
    public static final byte EV_QUIT = 1;
    public static final byte EV_COMMAND = 2;

    public static byte[] presence(PresenceEvent e) {
        return enc(o -> {
            o.writeByte(e.join() ? EV_JOIN : EV_QUIT);
            o.writeInt(e.tick());
            writeUuid(o, e.uuid());
            o.writeUTF(e.name());
            o.writeBoolean(e.fake());
        });
    }

    public static byte[] command(CommandEntry c) {
        return enc(o -> {
            o.writeByte(EV_COMMAND);
            o.writeInt(c.tick());
            o.writeUTF(c.sender());
            o.writeBoolean(c.player());
            o.writeUTF(c.line());
        });
    }

    public static void readEvent(DataInputStream i, java.util.List<PresenceEvent> presence,
                                 java.util.List<CommandEntry> commands) throws IOException {
        byte kind = i.readByte();
        int tick = i.readInt();
        switch (kind) {
            case EV_JOIN, EV_QUIT -> {
                UUID id = readUuid(i);
                String name = i.readUTF();
                boolean fake = i.readBoolean();
                presence.add(new PresenceEvent(tick, kind == EV_JOIN, id, name, fake));
            }
            case EV_COMMAND -> {
                String sender = i.readUTF();
                boolean player = i.readBoolean();
                String line = i.readUTF();
                commands.add(new CommandEntry(tick, sender, player, line));
            }
            default -> throw new IOException("Unknown event kind " + kind);
        }
    }

    // ---------------------------------------------------------------- reading

    /** Reads records until EOF. A truncated file (crash) just ends the stream early. */
    public static void readAll(File f, Logger log, RecordReader reader) {
        if (!f.exists()) return;
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new GZIPInputStream(new FileInputStream(f), 1 << 16), 1 << 16))) {
            while (true) reader.read(in);
        } catch (EOFException ignored) {
            // normal end of data
        } catch (IOException e) {
            log.warning("Problem while reading " + f.getName() + ": " + e.getMessage());
        }
    }
}
