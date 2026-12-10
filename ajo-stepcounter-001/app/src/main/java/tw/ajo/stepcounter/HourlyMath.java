package tw.ajo.stepcounter;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Pure-Java rules for assigning a STEP_COUNTER delta to an actual hour. */
public final class HourlyMath {
    private HourlyMath() {}
    private static final long MAX_GAP_NS=60L*60L*1000000000L;
    private static final double MAX_STEPS_PER_SECOND=5.0;

    /**
     * A step-counter event reports the time of its last step, NOT timestamps
     * for every step in the delta. We only assign the full delta if we have
     * consecutive samples within the exact same local clock hour; longer
     * gaps across hours remain unknown, never invented. Otherwise, leave it unknown.
     */
    public static boolean reliable(
            boolean sameBoot,long previousElapsedNs,long currentElapsedNs,
            long previousWallMs,long currentWallMs,long delta,ZoneId zone) {
        if(!sameBoot || previousElapsedNs<=0 || currentElapsedNs<=previousElapsedNs
                || previousWallMs<=0 || currentWallMs<=0 || delta<=0)return false;
        long gap=currentElapsedNs-previousElapsedNs;
        if(gap>MAX_GAP_NS)return false;
        if(delta>Math.ceil(gap / 1000000000.0*MAX_STEPS_PER_SECOND))return false;
        ZonedDateTime previous=Instant.ofEpochMilli(previousWallMs).atZone(zone);
        ZonedDateTime current=Instant.ofEpochMilli(currentWallMs).atZone(zone);
        return previous.toLocalDate().equals(current.toLocalDate())
                && previous.getHour()==current.getHour()
                && previous.getOffset().equals(current.getOffset());
    }

    /** STEP_DETECTOR and STEP_COUNTER observe many of the same steps.
     * Never add these two counts together. Select the stronger observation.
     */
    public static long observed(long detector,long counter) {
        return Math.max(0,Math.max(detector,counter));
    }

    /** Estimated uncovered part of the day. Not allocated to any hour. */
    public static long unknown(long dailyTotal,long[] observedHours) {
        long observedTotal=0;
        for(long v:observedHours) {
            if(v>0) observedTotal+=v;
        }
        return Math.max(0,dailyTotal-observedTotal);
    }
}
