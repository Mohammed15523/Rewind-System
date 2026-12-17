package dev.redcoder.rewindsystem.io;

import org.bukkit.NamespacedKey;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Potion effects <-> bytes. */
public final class EffectCodec {
    private EffectCodec() {}

    public static byte[] encode(Collection<PotionEffect> effects) {
        if (effects == null || effects.isEmpty()) return null;
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(bo);
            o.writeInt(effects.size());
            for (PotionEffect e : effects) {
                o.writeUTF(e.getType().getKey().toString());
                o.writeInt(e.getDuration());
                o.writeInt(e.getAmplifier());
                o.writeBoolean(e.isAmbient());
                o.writeBoolean(e.hasParticles());
                o.writeBoolean(e.hasIcon());
            }
            o.flush();
            return bo.toByteArray();
        } catch (Exception ex) {
            return null;
        }
    }

    /** elapsedTicks = how long after the sample the target moment is (reduces the remaining duration). */
    public static List<PotionEffect> decode(byte[] data, int elapsedTicks) {
        List<PotionEffect> out = new ArrayList<>();
        if (data == null) return out;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            int n = in.readInt();
            for (int k = 0; k < n; k++) {
                String key = in.readUTF();
                int duration = in.readInt();
                int amplifier = in.readInt();
                boolean ambient = in.readBoolean();
                boolean particles = in.readBoolean();
                boolean icon = in.readBoolean();
                NamespacedKey nk = NamespacedKey.fromString(key);
                PotionEffectType type = nk == null ? null : PotionEffectType.getByKey(nk);
                if (type == null) continue;
                if (duration >= 0) {
                    duration -= Math.max(0, elapsedTicks);
                    if (duration <= 0) continue;
                }
                out.add(new PotionEffect(type, duration, amplifier, ambient, particles, icon));
            }
        } catch (Exception ignored) {
            // return what we have
        }
        return out;
    }
}
