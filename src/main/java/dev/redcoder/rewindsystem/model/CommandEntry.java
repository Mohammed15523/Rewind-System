package dev.redcoder.rewindsystem.model;

/** A watched command (e.g. /fpp follow Bob Notch) typed while recording. Stored without the slash. */
public record CommandEntry(int tick, String sender, boolean player, String line) {}
