package tw.ajo.stepcounter;

import java.util.List;

/**
 * Each cumulative-counter delta covers (previous step time, current step time].
 * Detector timestamps within that exact interval describe steps already counted
 * by the cumulative sensor. Only the UNSEEN remainder can be added.
 */
public final class IntervalMerge {
    private IntervalMerge() {}

    /** Sorted timestamp list, strictly after start and on/before end. */
    public static long countDetector(List<Long> sorted,long startExclusive,long endInclusive) {
        if(sorted==null || sorted.isEmpty() || endInclusive<=startExclusive)return 0;
        return upperBound(sorted,endInclusive)-upperBound(sorted,startExclusive);
    }
    private static int upperBound(List<Long> values,long target) {
        int lo=0,hi=values.size();
        while(lo<hi) {
            int m=(lo+hi)>>>1;
            if(values.get(m)<=target)lo=m+1;
            else hi=m;
        }
        return lo;
    }

    public static long extraFromCounter(long delta,long detectorInsideInterval) {
        return Math.max(0,delta-Math.max(0,detectorInsideInterval));
    }
}
