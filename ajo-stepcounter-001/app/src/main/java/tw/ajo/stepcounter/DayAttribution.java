package tw.ajo.stepcounter;

/** Avoid guessing which day owns steps accumulated across a midnight gap. */
public final class DayAttribution {
    private DayAttribution() {}
    public static boolean sameCalendarDay(String previousDay,String currentDay) {
        return previousDay!=null && !previousDay.isEmpty()
                && currentDay!=null && previousDay.equals(currentDay);
    }
}
