package dev.redcoder.rewindsystem.model;

public record Cut(int id, int tick, String label, String author, long realTime,
                  String world, double x, double y, double z) {}
