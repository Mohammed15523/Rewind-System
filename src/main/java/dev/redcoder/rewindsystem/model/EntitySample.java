package dev.redcoder.rewindsystem.model;

import java.util.UUID;

public record EntitySample(int tick, UUID uuid, String type, String world,
                           double x, double y, double z, float yaw, float pitch,
                           double health, String nameJson, byte[] item) {}
