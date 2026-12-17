package dev.redcoder.rewindsystem.model;

import java.util.List;
import java.util.function.ToIntFunction;

public final class Timeline {
    private Timeline() {}

    /** Index of the last element whose tick is <= tick, or -1. List must be sorted by tick. */
    public static <T> int indexAtOrBefore(List<T> list, int tick, ToIntFunction<T> tickOf) {
        int lo = 0, hi = list.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (tickOf.applyAsInt(list.get(mid)) <= tick) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /** Smallest index whose change tick is > tick (list.size() if none). */
    public static int firstIndexAfter(List<BlockChange> list, int tick) {
        int lo = 0, hi = list.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (list.get(mid).tick() <= tick) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
