import java.util.Arrays;
import java.util.Collections;
import tw.ajo.stepcounter.IntervalMerge;

public class IntervalMergeTest {
    static void check(boolean ok,String description) {
        if(!ok)throw new AssertionError(description);
    }
    public static void main(String[] args) {
        check(IntervalMerge.countDetector(Arrays.asList(10L,20L,30L,40L),10,30)==2,
                "interval is exclusive at start and inclusive at end");
        check(IntervalMerge.countDetector(Arrays.asList(10L,20L,30L,40L),20,20)==0,
                "zero-width interval");
        check(IntervalMerge.countDetector(Collections.emptyList(),0,100)==0,
                "no detector observations");
        check(IntervalMerge.extraFromCounter(200,150)==50,"only missing steps added");
        check(IntervalMerge.extraFromCounter(120,130)==0,"no double counting");
        check(IntervalMerge.extraFromCounter(50,0)==50,"fully missing detector interval");
        // Disjoint sensor windows in the same hour: 100 detector steps then 200
        // independent counter steps = 300, not max(100,200).
        long disjoint=100+IntervalMerge.extraFromCounter(200,0);
        check(disjoint==300,"non-overlapping windows must sum");
        System.out.println("IntervalMergeTest passed");
    }
}
