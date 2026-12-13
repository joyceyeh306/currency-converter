import tw.ajo.stepcounter.DayAttribution;
public final class DayAttributionTest {
    private static void check(boolean ok,String message) {
        if(!ok)throw new AssertionError(message);
    }
    public static void main(String[] args) {
        check(DayAttribution.sameCalendarDay("2026-12-13","2026-12-13"),
                "ordinary same-day samples count to that date");
        check(!DayAttribution.sameCalendarDay("2026-12-12","2026-12-13"),
                "overnight gap must not all be assigned to next day");
        check(!DayAttribution.sameCalendarDay("","2026-12-13"),
                "missing baseline cannot justify date attribution");
        check(!DayAttribution.sameCalendarDay(null,"2026-12-13"),
                "null baseline must not justify date attribution");
        System.out.println("DayAttributionTest passed");
    }
}
