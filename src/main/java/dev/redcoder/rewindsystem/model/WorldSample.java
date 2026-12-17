package dev.redcoder.rewindsystem.model;

public record WorldSample(int tick, String world, long fullTime, boolean storm, boolean thunder,
                          int weatherDuration, int thunderDuration) {}
