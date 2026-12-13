package tw.ajo.stepcounter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.time.ZonedDateTime;

/** All counts and sensor baselines are saved in the SAME SQLite transaction. */
public final class StepStore extends SQLiteOpenHelper {
    private static final String DATABASE = "ajo_steps.db";
    private static final int VERSION = 4;
    private final Context context;

    public StepStore(Context c) {
        super(c.getApplicationContext(), DATABASE, null, VERSION);
        context = c.getApplicationContext();
    }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE days(day TEXT PRIMARY KEY NOT NULL, steps INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE state(k TEXT PRIMARY KEY NOT NULL, v TEXT NOT NULL)");
        createHourlyTable(db);
        createCounterHourlyTable(db);
        createV6Tables(db);
        markV6Cutover(db);
    }
    private static void createHourlyTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS hourly(" +
                "day TEXT NOT NULL, hour INTEGER NOT NULL, steps INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(day,hour))");
    }
    private static void createCounterHourlyTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS counter_hourly(" +
                "day TEXT NOT NULL, hour INTEGER NOT NULL, steps INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(day,hour))");
    }
    private static void createV6Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS v6_detector(" +
                "boot TEXT NOT NULL,event_ns INTEGER NOT NULL,day TEXT NOT NULL," +
                "hour INTEGER NOT NULL,delay_ms INTEGER NOT NULL," +
                "PRIMARY KEY(boot,event_ns))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_v6_detector_day ON v6_detector(day,hour)");
        db.execSQL("CREATE TABLE IF NOT EXISTS v6_counter(" +
                "boot TEXT NOT NULL,end_ns INTEGER NOT NULL,start_ns INTEGER NOT NULL," +
                "day TEXT NOT NULL,hour INTEGER NOT NULL,steps INTEGER NOT NULL," +
                "PRIMARY KEY(boot,end_ns))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_v6_counter_day ON v6_counter(day,hour)");
        db.execSQL("CREATE TABLE IF NOT EXISTS v6_diag(" +
                "day TEXT NOT NULL,metric TEXT NOT NULL,value INTEGER NOT NULL DEFAULT 0," +
                "PRIMARY KEY(day,metric))");
    }
    private void markV6Cutover(SQLiteDatabase db) {
        putState(db,"v6_day",LocalDate.now().toString());
        putState(db,"v6_cutover_elapsed",Long.toString(SystemClock.elapsedRealtimeNanos()));
        putState(db,"v6_cutover_boot",bootToken());
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // All migrations are additive. No DROP TABLE, no clearing steps or preferences.
        if(oldVersion>=1 && oldVersion<2 && newVersion>=2) createHourlyTable(db);
        if(oldVersion>=1 && oldVersion<3 && newVersion>=3) createCounterHourlyTable(db);
        if(oldVersion>=1 && oldVersion<4 && newVersion>=4) {
            createV6Tables(db);
            markV6Cutover(db);
        }
        if(oldVersion<1 || newVersion>4)
            throw new IllegalStateException("Unsupported migration: "+oldVersion+" to "+newVersion);
    }
    private static String getState(SQLiteDatabase db, String key) {
        try (Cursor c=db.rawQuery("SELECT v FROM state WHERE k=?",new String[]{key})) {
            return c.moveToFirst()?c.getString(0):"";
        }
    }
    private static void putState(SQLiteDatabase db, String key, String value) {
        ContentValues cv=new ContentValues();
        cv.put("k",key); cv.put("v",value);
        db.insertWithOnConflict("state",null,cv,SQLiteDatabase.CONFLICT_REPLACE);
    }
    private static long parseLong(String s,long fallback) {
        try { return Long.parseLong(s); } catch(Exception e) { return fallback; }
    }
    private static void increase(SQLiteDatabase db,String day,String metric,long amount) {
        if(amount<=0)return;
        db.execSQL("INSERT OR IGNORE INTO v6_diag(day,metric,value) VALUES(?,?,0)",
                new Object[]{day,metric});
        db.execSQL("UPDATE v6_diag SET value=value+? WHERE day=? AND metric=?",
                new Object[]{amount,day,metric});
    }
    private static void maximum(SQLiteDatabase db,String day,String metric,long amount) {
        if(amount<0)return;
        db.execSQL("INSERT OR IGNORE INTO v6_diag(day,metric,value) VALUES(?,?,0)",
                new Object[]{day,metric});
        db.execSQL("UPDATE v6_diag SET value=MAX(value,?) WHERE day=? AND metric=?",
                new Object[]{amount,day,metric});
    }
    public static void recordSetup(Context context,boolean wake,int fifo) {
        try(StepStore store=new StepStore(context)) {
            SQLiteDatabase db=store.getWritableDatabase();
            db.beginTransaction();
            try {
                String day=LocalDate.now().toString();
                putState(db,"v6_sensor_wakeup",wake?"1":"0");
                putState(db,"v6_sensor_fifo",Integer.toString(fifo));
                increase(db,day,"register_count",1);
                increase(db,day,wake?"wakeup_registration":"regular_registration",1);
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
        }
    }
    public static void recordStop(Context context) {
        try(StepStore store=new StepStore(context)) {
            SQLiteDatabase db=store.getWritableDatabase();
            db.beginTransaction();
            try {
                increase(db,LocalDate.now().toString(),"service_stop",1);
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
        }
    }
    public synchronized String sensorMode() {
        SQLiteDatabase db=getReadableDatabase();
        String wake=getState(db,"v6_sensor_wakeup");
        if(wake.isEmpty())return "尚未偵測";
        return "1".equals(wake)?"喚醒型":"一般型";
    }
    public synchronized String sensorFifo() {
        return getState(getReadableDatabase(),"v6_sensor_fifo");
    }
    public synchronized Map<String,Long> diagnostics(LocalDate date) {
        Map<String,Long> result=new HashMap<>();
        try(Cursor c=getReadableDatabase().rawQuery(
                "SELECT metric,value FROM v6_diag WHERE day=?",
                new String[]{date.toString()})) {
            while(c.moveToNext())result.put(c.getString(0),c.getLong(1));
        }
        return result;
    }
    public synchronized boolean inV6Period(LocalDate date) {
        String day=getState(getReadableDatabase(),"v6_day");
        return !day.isEmpty()&&!date.isBefore(LocalDate.parse(day));
    }
    private String bootToken() {
        try {
            int count=Settings.Global.getInt(context.getContentResolver(),Settings.Global.BOOT_COUNT,-1);
            if(count>=0) return "b:"+count;
        } catch(Exception ignored) {}
        // Fallback for OEMs hiding BOOT_COUNT. Larger clock jumps intentionally rebase.
        long approx=System.currentTimeMillis()-SystemClock.elapsedRealtime();
        return "t:"+Math.round((double)approx/600000.0);
    }
    /** Timestamp belongs to the LAST step of the aggregated event, not delivery. */
    public static synchronized long record(Context context,long counter,long eventElapsedNanos) {
        if(counter<0) return 0;
        StepStore store=new StepStore(context);
        SQLiteDatabase db=store.getWritableDatabase();
        long now=System.currentTimeMillis();
        long ageNanos=SystemClock.elapsedRealtimeNanos()-eventElapsedNanos;
        long age=eventElapsedNanos>0 && ageNanos>=0
                ? Math.min(ageNanos/1000000L,7L*86400000L):0;
        long eventTime=now-age;
        String day=Instant.ofEpochMilli(eventTime).atZone(ZoneId.systemDefault()).toLocalDate().toString();
        String boot=store.bootToken();
        long total;
        db.beginTransaction();
        try {
            String oldBoot=getState(db,"boot");
            long oldCounter=parseLong(getState(db,"counter"),-1);
            long delta=StepMath.newSteps(oldBoot,oldCounter,boot,counter);
            String oldDay=getState(db,"day");
            long previousNs=parseLong(getState(db,"sample_elapsed_ns"),-1);
            long previousWall=parseLong(getState(db,"sample_time"),-1);
            db.execSQL("INSERT OR IGNORE INTO days(day,steps) VALUES(?,0)",new Object[]{day});
            if(delta>0) {
                // A cumulative counter reports a total since boot, not separate
                // calendar-day totals. When no reading spans midnight, its
                // delta CANNOT be assigned to either date with confidence.
                // Preserve it separately instead of inflating the next day.
                if(!DayAttribution.sameCalendarDay(oldDay,day)) {
                    increase(db,day,"unknown_calendar_day_steps",delta);
                    increase(db,day,"unknown_calendar_day_events",1);
                    putState(db,"boundary_warning",day);
                } else {
                    db.execSQL("UPDATE days SET steps=steps+? WHERE day=?",new Object[]{delta,day});
                }
                // V6 interval provenance prevents combining steps recorded in
                // disjoint windows by the two hardware sensors.
                String v6Boot=getState(db,"v6_prev_boot");
                long v6Raw=parseLong(getState(db,"v6_prev_counter"),-1);
                long v6PrevNs=parseLong(getState(db,"v6_prev_ns"),-1);
                long v6PrevWall=parseLong(getState(db,"v6_prev_wall"),-1);
                boolean sameBaseline=StepMath.newSteps(v6Boot,v6Raw,boot,counter)==delta;
                if(DayAttribution.sameCalendarDay(oldDay,day) && sameBaseline && HourlyMath.reliable(
                        boot.equals(v6Boot),v6PrevNs,eventElapsedNanos,
                        v6PrevWall,eventTime,delta,ZoneId.systemDefault())) {
                    ContentValues segment=new ContentValues();
                    segment.put("boot",boot);segment.put("end_ns",eventElapsedNanos);
                    segment.put("start_ns",v6PrevNs);segment.put("day",day);
                    segment.put("hour",Instant.ofEpochMilli(eventTime)
                            .atZone(ZoneId.systemDefault()).getHour());
                    segment.put("steps",delta);
                    db.insertWithOnConflict("v6_counter",null,segment,SQLiteDatabase.CONFLICT_IGNORE);
                    increase(db,day,"counter_eligible_steps",delta);
                } else {
                    if(DayAttribution.sameCalendarDay(oldDay,day)) {
                        String reason=sameBaseline?reasonForUnallocated(
                                v6Boot,boot,v6PrevNs,eventElapsedNanos,v6PrevWall,eventTime,delta)
                                :"unknown_baseline";
                        increase(db,day,reason,delta);
                    }
                }
            }
            putState(db,"boot",boot);
            putState(db,"counter",Long.toString(counter));
            putState(db,"day",day);
            putState(db,"sample_time",Long.toString(eventTime));
            putState(db,"sample_elapsed_ns",Long.toString(eventElapsedNanos));
            putState(db,"v6_prev_boot",boot);
            putState(db,"v6_prev_counter",Long.toString(counter));
            putState(db,"v6_prev_ns",Long.toString(eventElapsedNanos));
            putState(db,"v6_prev_wall",Long.toString(eventTime));
            increase(db,day,"counter_events",1);
            long sensorLag=SystemClock.elapsedRealtimeNanos()-eventElapsedNanos;
            if(sensorLag>0)maximum(db,day,"counter_max_lag_ms",sensorLag/1000000L);
            db.setTransactionSuccessful();
            total=readDay(db,LocalDate.now().toString());
        } finally { db.endTransaction(); store.close(); }
        return total;
    }
    private static String reasonForUnallocated(String previousBoot,String currentBoot,
            long beforeNs,long afterNs,long beforeWall,long afterWall,long steps) {
        if(previousBoot==null || !previousBoot.equals(currentBoot))return "unknown_reboot";
        if(beforeNs<=0 || beforeWall<=0 || afterNs<=beforeNs)return "unknown_baseline";
        ZonedDateTime a=Instant.ofEpochMilli(beforeWall).atZone(ZoneId.systemDefault());
        ZonedDateTime b=Instant.ofEpochMilli(afterWall).atZone(ZoneId.systemDefault());
        if(!a.toLocalDate().equals(b.toLocalDate()) || a.getHour()!=b.getHour()
                || !a.getOffset().equals(b.getOffset()))return "unknown_cross_hour";
        if(steps>Math.ceil((afterNs-beforeNs)/1.0e9*5.0))
            return "unknown_cadence";
        return "unknown_other";
    }

    public static final class DetectorSample {
        public final long elapsedNs;
        public final long wallMs;
        public final long lagMs;
        public DetectorSample(long elapsedNs,long wallMs,long lagMs) {
            this.elapsedNs=elapsedNs;this.wallMs=wallMs;this.lagMs=lagMs;
        }
    }
    /** One transaction for a batch, rather than a database open per footstep. */
    public static synchronized void recordDetectorBatch(Context context,List<DetectorSample> samples) {
        if(samples==null || samples.isEmpty())return;
        try(StepStore store=new StepStore(context)) {
            SQLiteDatabase db=store.getWritableDatabase();
            String boot=store.bootToken();
            String cutoverBoot=getState(db,"v6_cutover_boot");
            long cutoverNs=parseLong(getState(db,"v6_cutover_elapsed"),0);
            db.beginTransaction();
            try {
                Map<String,long[]> metrics=new HashMap<>();
                for(DetectorSample e:samples) {
                    if(e.elapsedNs<=0 || e.wallMs<=0 || e.lagMs<0
                            || e.lagMs>7L*86400000L)continue;
                    if(boot.equals(cutoverBoot) && e.elapsedNs<cutoverNs)continue;
                    ZonedDateTime when=Instant.ofEpochMilli(e.wallMs).atZone(ZoneId.systemDefault());
                    String day=when.toLocalDate().toString();
                    ContentValues values=new ContentValues();
                    values.put("boot",boot);
                    values.put("event_ns",e.elapsedNs);
                    values.put("day",day);
                    values.put("hour",when.getHour());
                    values.put("delay_ms",e.lagMs);
                    long inserted=db.insertWithOnConflict("v6_detector",null,values,
                            SQLiteDatabase.CONFLICT_IGNORE);
                    if(inserted<0)continue;
                    long[] m=metrics.computeIfAbsent(day,k->new long[3]);
                    m[0]++;
                    m[1]=Math.max(m[1],e.lagMs);
                    if(e.lagMs>=30000)m[2]++;
                }
                for(Map.Entry<String,long[]> e:metrics.entrySet()) {
                    increase(db,e.getKey(),"detector_events",e.getValue()[0]);
                    maximum(db,e.getKey(),"detector_max_lag_ms",e.getValue()[1]);
                    increase(db,e.getKey(),"detector_lag_over_30s",e.getValue()[2]);
                }
                db.setTransactionSuccessful();
            } finally {db.endTransaction();}
        }
    }

    private static long readDay(SQLiteDatabase db,String day) {
        try(Cursor c=db.rawQuery("SELECT steps FROM days WHERE day=?",new String[]{day})) {
            return c.moveToFirst()?c.getLong(0):0;
        }
    }
    /** Intentionally paused recording must NOT count intervening steps on restart. */
    public static synchronized void clearBaseline(Context context) {
        StepStore store=new StepStore(context);
        SQLiteDatabase db=store.getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("state","k IN (?,?,?,?,?,?,?)",new String[]{
                    "boot","counter","sample_elapsed_ns","v6_prev_boot",
                    "v6_prev_counter","v6_prev_ns","v6_prev_wall"});
            db.setTransactionSuccessful();
        } finally { db.endTransaction();store.close(); }
    }
    public synchronized void ensureToday() {
        SQLiteDatabase db=getWritableDatabase();
        db.execSQL("INSERT OR IGNORE INTO days(day,steps) VALUES(?,0)",
                new Object[]{LocalDate.now().toString()});
    }
    /** 
     * One real STEP_DETECTOR event = one step at the sensor timestamp.
     * This writes an independent per-hour series WITHOUT changing the daily total.
     * Sensor gaps are not interpolated or backfilled.
     */
    public synchronized void recordDetectorEvent(long eventElapsedNanos) {
        if(eventElapsedNanos<=0) return;
        long lag=SystemClock.elapsedRealtimeNanos()-eventElapsedNanos;
        if(lag<0 || lag>7L*86400000000000L) return;
        long eventTime=System.currentTimeMillis()-(lag/1000000L);
        java.time.ZonedDateTime when=Instant.ofEpochMilli(eventTime).atZone(ZoneId.systemDefault());
        String day=when.toLocalDate().toString();
        int hour=when.getHour();
        // Keep this SQLiteOpenHelper open in the foreground service, rather
        // than reopening and closing the database for every individual step.
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("INSERT OR IGNORE INTO days(day,steps) VALUES(?,0)",
                new Object[]{day});
            db.execSQL("INSERT OR IGNORE INTO hourly(day,hour,steps) VALUES(?,?,0)",
                new Object[]{day,hour});
            db.execSQL("UPDATE hourly SET steps=steps+1 WHERE day=? AND hour=?",
                new Object[]{day,hour});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    public static synchronized void recordDetector(Context context,long eventElapsedNanos) {
        try(StepStore store=new StepStore(context)) {
            store.recordDetectorEvent(eventElapsedNanos);
        }
    }
    /** 005 records are read intact; 006 records start at v6_day.
     * On the first upgrade date, old observations and new intervals are disjoint.
     */
    public synchronized long[] hourly(LocalDate date) {
        SQLiteDatabase db=getReadableDatabase();
        String start=getState(db,"v6_day");
        boolean legacy=start.isEmpty() || !date.isAfter(LocalDate.parse(start));
        boolean v6=!start.isEmpty() && !date.isBefore(LocalDate.parse(start));
        long[] h=new long[24];
        if(legacy) {
            try(Cursor c=db.rawQuery(
                    "SELECT hour,steps FROM hourly WHERE day=? ORDER BY hour",
                    new String[]{date.toString()})) {
                while(c.moveToNext()) {
                    int at=c.getInt(0);
                    if(at>=0&&at<24) h[at]=c.getLong(1);
                }
            }
            try(Cursor c=db.rawQuery(
                    "SELECT hour,steps FROM counter_hourly WHERE day=? ORDER BY hour",
                    new String[]{date.toString()})) {
                while(c.moveToNext()) {
                    int at=c.getInt(0);
                    if(at>=0&&at<24)h[at]=HourlyMath.observed(h[at],c.getLong(1));
                }
            }
        }
        if(v6) {
            Map<String,List<Long>> bySensorBootHour=new HashMap<>();
            try(Cursor c=db.rawQuery(
                    "SELECT boot,hour,event_ns FROM v6_detector WHERE day=? ORDER BY boot,hour,event_ns",
                    new String[]{date.toString()})) {
                while(c.moveToNext()) {
                    int hour=c.getInt(1);
                    if(hour<0||hour>=24)continue;
                    String key=c.getString(0)+"|"+hour;
                    bySensorBootHour.computeIfAbsent(key,k->new ArrayList<>()).add(c.getLong(2));
                    h[hour]++;
                }
            }
            try(Cursor c=db.rawQuery(
                    "SELECT boot,hour,start_ns,end_ns,steps FROM v6_counter WHERE day=? ORDER BY boot,hour,start_ns",
                    new String[]{date.toString()})) {
                while(c.moveToNext()) {
                    int hour=c.getInt(1);
                    if(hour<0||hour>=24)continue;
                    List<Long> detector=bySensorBootHour.get(c.getString(0)+"|"+hour);
                    long overlapping=IntervalMerge.countDetector(detector,c.getLong(2),c.getLong(3));
                    h[hour]+=IntervalMerge.extraFromCounter(c.getLong(4),overlapping);
                }
            }
        }
        return h;
    }
    public synchronized boolean hasHourly(LocalDate date) {
        SQLiteDatabase db=getReadableDatabase();
        for(String table:new String[]{"hourly","counter_hourly","v6_detector","v6_counter"}) {
            try(Cursor c=db.rawQuery("SELECT 1 FROM "+table+" WHERE day=? LIMIT 1",
                    new String[]{date.toString()})) {
                if(c.moveToFirst())return true;
            }
        }
        return false;
    }
    public synchronized boolean hasDay(LocalDate date) {
        try(Cursor c=getReadableDatabase().rawQuery(
                "SELECT 1 FROM days WHERE day=?",new String[]{date.toString()})) {
            return c.moveToFirst();
        }
    }
    public synchronized long day(LocalDate date) {
        SQLiteDatabase db=getReadableDatabase();
        return readDay(db,date.toString());
    }
    public synchronized long sum(LocalDate from,LocalDate to) {
        SQLiteDatabase db=getReadableDatabase();
        try(Cursor c=db.rawQuery("SELECT COALESCE(SUM(steps),0) FROM days WHERE day>=? AND day<=?",
                new String[]{from.toString(),to.toString()})) {
            return c.moveToFirst()?c.getLong(0):0;
        }
    }
    public synchronized long lastSample() {
        return parseLong(getState(getReadableDatabase(),"sample_time"),0);
    }
    public synchronized String warningDate() {
        return getState(getReadableDatabase(),"boundary_warning");
    }
    public synchronized JSONObject backupJson() throws JSONException {
        SQLiteDatabase db=getReadableDatabase();
        JSONObject root=new JSONObject();
        root.put("format","ajo-stepcounter");
        root.put("version",4);
        root.put("exported_at",Instant.now().toString());
        JSONArray days=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT day,steps FROM days ORDER BY day ASC",null)) {
            while(c.moveToNext()) {
                JSONObject d=new JSONObject();
                d.put("day",c.getString(0)); d.put("steps",c.getLong(1)); days.put(d);
            }
        }
        root.put("days",days);
        JSONArray hours=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT day,hour,steps FROM hourly ORDER BY day,hour",null)) {
            while(c.moveToNext()) {
                JSONObject point=new JSONObject();
                point.put("day",c.getString(0));
                point.put("hour",c.getInt(1));
                point.put("steps",c.getLong(2));
                hours.put(point);
            }
        }
        root.put("hourly",hours);
        JSONArray trusted=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT day,hour,steps FROM counter_hourly ORDER BY day,hour",null)) {
            while(c.moveToNext()) {
                JSONObject point=new JSONObject();
                point.put("day",c.getString(0));
                point.put("hour",c.getInt(1));
                point.put("steps",c.getLong(2));
                trusted.put(point);
            }
        }
        root.put("counter_hourly",trusted);
        root.put("v6_day",getState(db,"v6_day"));
        JSONArray detector=new JSONArray();
        try(Cursor c=db.rawQuery(
                "SELECT boot,event_ns,day,hour,delay_ms FROM v6_detector ORDER BY day,hour,event_ns",null)) {
            while(c.moveToNext()) {
                JSONObject item=new JSONObject();
                item.put("boot",c.getString(0));item.put("elapsed",c.getLong(1));
                item.put("day",c.getString(2));item.put("hour",c.getInt(3));
                item.put("delay",c.getLong(4));
                detector.put(item);
            }
        }
        root.put("v6_detector",detector);
        JSONArray intervals=new JSONArray();
        try(Cursor c=db.rawQuery(
                "SELECT boot,end_ns,start_ns,day,hour,steps FROM v6_counter ORDER BY day,hour,end_ns",null)) {
            while(c.moveToNext()) {
                JSONObject item=new JSONObject();
                item.put("boot",c.getString(0));item.put("end",c.getLong(1));
                item.put("start",c.getLong(2));item.put("day",c.getString(3));
                item.put("hour",c.getInt(4));item.put("steps",c.getLong(5));
                intervals.put(item);
            }
        }
        root.put("v6_counter",intervals);
        JSONArray diagnostics=new JSONArray();
        try(Cursor c=db.rawQuery("SELECT day,metric,value FROM v6_diag ORDER BY day,metric",null)) {
            while(c.moveToNext()) {
                JSONObject item=new JSONObject();
                item.put("day",c.getString(0));item.put("metric",c.getString(1));
                item.put("value",c.getLong(2));
                diagnostics.put(item);
            }
        }
        root.put("v6_diag",diagnostics);
        return root;
    }
    /** Import replaces history. Baseline is discarded to prevent double-counting. */
    public static synchronized int restore(Context context,String json) throws JSONException {
        JSONObject root=new JSONObject(json);
        int backupVersion=root.optInt("version");
        if(!"ajo-stepcounter".equals(root.optString("format"))||(backupVersion!=1 && backupVersion!=2 && backupVersion!=3 && backupVersion!=4))
            throw new JSONException("檔案不是支援版本的ㄚ喬計步器備份");
        JSONArray days=root.getJSONArray("days");
        if(days.length()>30000) throw new JSONException("紀錄筆數過多");
        Map<String,Long> parsed=new HashMap<>();
        for(int i=0;i<days.length();i++) {
            JSONObject d=days.getJSONObject(i);
            String date=d.getString("day");
            if(!date.matches("\\d{4}-\\d{2}-\\d{2}"))
                throw new JSONException("日期格式有誤");
            try {
                if(!LocalDate.parse(date).toString().equals(date))
                    throw new IllegalArgumentException("date");
            } catch(Exception e) { throw new JSONException("日期無效: "+date); }
            long steps=d.getLong("steps");
            if(steps<0||steps>10000000L) throw new JSONException("步數無效: "+date);
            if(parsed.containsKey(date)) throw new JSONException("重複日期: "+date);
            parsed.put(date,steps);
        }
        Map<String,Long> parsedHours=new HashMap<>();
        if(backupVersion>=2) {
            JSONArray data=root.getJSONArray("hourly");
            if(data.length()>720000)throw new JSONException("時段資料筆數過多");
            for(int i=0;i<data.length();i++) {
                JSONObject point=data.getJSONObject(i);
                String date=point.getString("day");
                int hour=point.getInt("hour");
                long steps=point.getLong("steps");
                try {
                    if(!LocalDate.parse(date).toString().equals(date))
                        throw new IllegalArgumentException("Invalid date");
                } catch(Exception invalid) {
                    throw new JSONException("時段日期無效: "+date);
                }
                if(hour<0||hour>23||steps<0||steps>10000000L)
                    throw new JSONException("時段資料無效");
                if(!parsed.containsKey(date))throw new JSONException("時段日期沒有每日資料: "+date);
                String key=date+"|"+hour;
                if(parsedHours.put(key,steps)!=null)throw new JSONException("時段紀錄重複");
            }
        }
        Map<String,Long> parsedCounterHours=new HashMap<>();
        if(backupVersion>=3) {
            JSONArray data=root.getJSONArray("counter_hourly");
            if(data.length()>720000)throw new JSONException("計步器時段紀錄筆數過多");
            for(int i=0;i<data.length();i++) {
                JSONObject point=data.getJSONObject(i);
                String date=point.getString("day");
                int hour=point.getInt("hour");
                long steps=point.getLong("steps");
                try {
                    if(!LocalDate.parse(date).toString().equals(date))
                        throw new IllegalArgumentException("Invalid date");
                } catch(Exception invalid) {
                    throw new JSONException("計步器時段日期無效: "+date);
                }
                if(hour<0||hour>23||steps<0||steps>10000000L||!parsed.containsKey(date))
                    throw new JSONException("計步器時段資料無效");
                String key=date+"|"+hour;
                if(parsedCounterHours.put(key,steps)!=null)
                    throw new JSONException("計步器時段紀錄重複");
            }
        }
        // Validate all new-format records BEFORE clearing anything. A failed
        // import must roll back the transaction and preserve the active history.
        JSONArray v6Detector=backupVersion==4?root.getJSONArray("v6_detector"):new JSONArray();
        JSONArray v6Counter=backupVersion==4?root.getJSONArray("v6_counter"):new JSONArray();
        JSONArray v6Diag=backupVersion==4?root.getJSONArray("v6_diag"):new JSONArray();
        if(v6Detector.length()>5000000 || v6Counter.length()>1000000
                || v6Diag.length()>100000)throw new JSONException("診斷資料筆數過多");
        if(parsed.isEmpty())throw new JSONException("備份沒有每日紀錄，為避免清空資料已停止還原");
        StepStore store=new StepStore(context);
        SQLiteDatabase db=store.getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("days",null,null);
            db.delete("state",null,null);
            db.delete("hourly",null,null);
            db.delete("counter_hourly",null,null);
            db.delete("v6_detector",null,null);
            db.delete("v6_counter",null,null);
            db.delete("v6_diag",null,null);
            for(Map.Entry<String,Long> it:parsed.entrySet()) {
                ContentValues row=new ContentValues();
                row.put("day",it.getKey()); row.put("steps",it.getValue());
                db.insertOrThrow("days",null,row);
            }
            for(Map.Entry<String,Long> it:parsedHours.entrySet()) {
                String[] parts=it.getKey().split("\\|");
                ContentValues row=new ContentValues();
                row.put("day",parts[0]);
                row.put("hour",Integer.parseInt(parts[1]));
                row.put("steps",it.getValue());
                db.insertOrThrow("hourly",null,row);
            }
            for(Map.Entry<String,Long> it:parsedCounterHours.entrySet()) {
                String[] parts=it.getKey().split("\\|");
                ContentValues row=new ContentValues();
                row.put("day",parts[0]);
                row.put("hour",Integer.parseInt(parts[1]));
                row.put("steps",it.getValue());
                db.insertOrThrow("counter_hourly",null,row);
            }
            for(int i=0;i<v6Detector.length();i++) {
                JSONObject row=v6Detector.getJSONObject(i);
                String day=row.getString("day"),boot=row.getString("boot");
                int hour=row.getInt("hour");
                long ns=row.getLong("elapsed"),delay=row.getLong("delay");
                try {
                    if(!LocalDate.parse(day).toString().equals(day))
                        throw new IllegalArgumentException("Invalid date");
                } catch(Exception invalid){throw new JSONException("逐步日期不合法");}
                if(hour<0||hour>=24||ns<=0||delay<0
                        ||boot.length()<1||boot.length()>100)
                    throw new JSONException("逐步時間資料不合法");
                ContentValues cv=new ContentValues();
                cv.put("boot",boot);cv.put("event_ns",ns);
                cv.put("day",day);cv.put("hour",hour);cv.put("delay_ms",delay);
                db.insertOrThrow("v6_detector",null,cv);
            }
            for(int i=0;i<v6Counter.length();i++) {
                JSONObject row=v6Counter.getJSONObject(i);
                String day=row.getString("day"),boot=row.getString("boot");
                int hour=row.getInt("hour");
                long startNs=row.getLong("start"),endNs=row.getLong("end"),steps=row.getLong("steps");
                try {
                    if(!LocalDate.parse(day).toString().equals(day))
                        throw new IllegalArgumentException("Invalid date");
                } catch(Exception invalid){throw new JSONException("計步區間日期不合法");}
                if(hour<0||hour>=24||startNs<=0
                        ||endNs<=startNs||steps<=0||steps>10000000L
                        ||boot.length()<1||boot.length()>100)
                    throw new JSONException("累積時間區間資料不合法");
                ContentValues cv=new ContentValues();
                cv.put("boot",boot);cv.put("start_ns",startNs);cv.put("end_ns",endNs);
                cv.put("day",day);cv.put("hour",hour);cv.put("steps",steps);
                db.insertOrThrow("v6_counter",null,cv);
            }
            for(int i=0;i<v6Diag.length();i++) {
                JSONObject row=v6Diag.getJSONObject(i);
                String day=row.getString("day"),metric=row.getString("metric");
                long value=row.getLong("value");
                try {
                    if(!LocalDate.parse(day).toString().equals(day))
                        throw new IllegalArgumentException("Invalid date");
                } catch(Exception invalid){throw new JSONException("診斷日期不合法");}
                if(metric.length()<1||metric.length()>100||value<0)
                    throw new JSONException("診斷紀錄不合法");
                ContentValues cv=new ContentValues();
                cv.put("day",day);cv.put("metric",metric);cv.put("value",value);
                db.insertOrThrow("v6_diag",null,cv);
            }
            if(backupVersion==4) {
                String originalDay=root.optString("v6_day","");
                try {LocalDate.parse(originalDay);} catch(Exception invalid) {
                    throw new JSONException("升級日期資料不合法");
                }
                putState(db,"v6_day",originalDay);
            } else putState(db,"v6_day",LocalDate.now().toString());
            putState(db,"v6_cutover_elapsed",Long.toString(SystemClock.elapsedRealtimeNanos()));
            putState(db,"v6_cutover_boot",store.bootToken());
            db.setTransactionSuccessful();
        } finally { db.endTransaction();store.close(); }
        return parsed.size();
    }
}
