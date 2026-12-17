package dev.redcoder.rewindsystem.model;

import java.util.UUID;

public record PlayerSample(int tick, UUID uuid, String name, String world,
                           double x, double y, double z, float yaw, float pitch,
                           double health, int food, int gameMode,
                           int level, float exp, int heldSlot,
                           int flags, byte[] effects, byte[] inventory) {
    public static final int SNEAKING = 1, SPRINTING = 2, SWIMMING = 4, GLIDING = 8,
            SLEEPING = 16, FLYING = 32, BLOCKING = 64, FAKE = 128;

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }
}
