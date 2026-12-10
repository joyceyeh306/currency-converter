import tw.ajo.stepcounter.HourlyMath;
import java.time.*;
public final class HourlyMathTest {
    private static void expect(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
    private static long ms(String time) {
        return Instant.parse(time).toEpochMilli();
    }
    public static void main(String[] args) {
        ZoneId seoul=ZoneId.of("Asia/Seoul");
        long a=ms("2026-12-02T11:10:00Z");
        long b=ms("2026-12-02T11:20:00Z");
        long ns=600L*1000000000L;
        expect(HourlyMath.reliable(true,1_000_000_000L,ns+1_000_000_000L,
                a,b,850,seoul),"same hour with plausible steps");
        expect(!HourlyMath.reliable(true,1_000_000_000L,ns+1_000_000_000L,
                a,b,4000,seoul),"impossible cadence rejected");
        expect(!HourlyMath.reliable(false,1_000_000_000L,ns+1_000_000_000L,
                a,b,850,seoul),"boot changed rejected");
        expect(HourlyMath.reliable(true,1_000_000_000L,40L*60*1000000000L,
                ms("2026-12-02T11:01:00Z"),
                ms("2026-12-02T11:41:00Z"),850,seoul),
                "same-hour 40 minute gap can still be accurately attributed");
        expect(!HourlyMath.reliable(true,1_000_000_000L,ns+1_000_000_000L,
                a,ms("2026-12-02T12:00:00Z"),850,seoul),"cross hour rejected");
        expect(HourlyMath.observed(300,800)==800,"counter augments detector");
        expect(HourlyMath.observed(900,800)==900,"detector observed higher");
        expect(HourlyMath.unknown(2300,new long[]{200,400,500})==1200,"unknown remainder");
        expect(HourlyMath.unknown(200,new long[]{201})==0,"nonnegative remainder");
        System.out.println("HourlyMathTest passed");
    }
}
