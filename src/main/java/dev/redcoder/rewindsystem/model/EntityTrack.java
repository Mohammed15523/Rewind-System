package dev.redcoder.rewindsystem.model;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Everything we know about one entity during a session. */
public final class EntityTrack {
    public final UUID uuid;
    public String type;
    public int firstTick;
    /** true if we saw it spawn during the recording (so it can be removed when rewinding before that). */
    public boolean born;
    /** tick at which the entity was really removed (death, despawn, pickup...), -1 if never. */
    public int removedTick = -1;
    public final List<EntitySample> samples = new ArrayList<>();

    public EntityTrack(UUID uuid, String type, int firstTick) {
        this.uuid = uuid;
        this.type = type;
        this.firstTick = firstTick;
    }
}
