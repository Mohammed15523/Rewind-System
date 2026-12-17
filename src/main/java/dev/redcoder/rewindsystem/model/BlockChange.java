package dev.redcoder.rewindsystem.model;

public record BlockChange(int tick, String world, int x, int y, int z, BlockSnap before, BlockSnap after) {}
