package dev.redcoder.rewindsystem.model;

import java.util.UUID;

/** A player (or fake player) joined / left the server during the recording. */
public record PresenceEvent(int tick, boolean join, UUID uuid, String name, boolean fake) {}
