package tw.ajo.stepcounter;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.HandlerThread;
import android.os.Handler;
import android.os.Process;
import java.util.ArrayList;
import android.preference.PreferenceManager;
import java.time.LocalDate;
import java.text.NumberFormat;
import java.util.Locale;

/** Health foreground service: never schedules a high-frequency polling loop. */
public final class StepService extends Service implements SensorEventListener {
    private static final String CHANNEL="ajo_step_recording";
    private static final int NOTIFICATION_ID=302;
    private SensorManager manager;
    private Sensor counter;
    private Sensor detector;
    private HandlerThread sensorThread;
    private Handler sensorHandler;
    private HandlerThread counterThread;
    private Handler counterHandler;
    private final ArrayList<StepStore.DetectorSample> pendingSteps=new ArrayList<>();
    private final Runnable scheduledFlush=this::flushDetector;
    private long lastFlushMs=0;
    public static volatile boolean hourlySensorReady=false;
    private long lastUiUpdate=0;
    public static volatile boolean running=false;
    public static volatile boolean sensorReady=false;

    public static boolean enabled(Context context) {
        return context.getSharedPreferences("ajo",Context.MODE_PRIVATE).getBoolean("enabled",false);
    }
    public static void setEnabled(Context context,boolean value) {
        context.getSharedPreferences("ajo",Context.MODE_PRIVATE).edit().putBoolean("enabled",value).commit();
    }
    public static void start(Context context) {
        if(!enabled(context)) return;
        if(context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED) return;
        try {
            Intent i=new Intent(context,StepService.class);
            if(Build.VERSION.SDK_INT>=26) context.startForegroundService(i);
            else context.startService(i);
        } catch(Exception e) {
            context.getSharedPreferences("ajo",Context.MODE_PRIVATE).edit()
                    .putString("last_error",e.getClass().getSimpleName()).apply();
        }
    }
    public static void stop(Context context) {
        context.stopService(new Intent(context,StepService.class));
        StepWidget.updateAll(context);
    }
    @Override public void onCreate() {
        super.onCreate();
        running=true;
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(!enabled(this) || checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED) {
            stopSelf(); return START_NOT_STICKY;
        }
        try {
            NotificationManager nm=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"計步紀錄",NotificationManager.IMPORTANCE_LOW));
            Notification n=notification();
            if(Build.VERSION.SDK_INT>=34) startForeground(NOTIFICATION_ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);
            else startForeground(NOTIFICATION_ID,n);
            if(manager==null) {
                manager=(SensorManager)getSystemService(SENSOR_SERVICE);
                sensorThread=new HandlerThread("AjoStepDetector",Process.THREAD_PRIORITY_BACKGROUND);
                sensorThread.start();
                sensorHandler=new Handler(sensorThread.getLooper());
                // Do not run the authoritative daily counter on the same queue as
                // batched detector SQLite writes: separate delivery & processing.
                counterThread=new HandlerThread("AjoStepCounter",Process.THREAD_PRIORITY_DEFAULT);
                counterThread.start();
                counterHandler=new Handler(counterThread.getLooper());
                counter=manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
                if(counter!=null) sensorReady=manager.registerListener(this,counter,
                        SensorManager.SENSOR_DELAY_NORMAL,0,counterHandler);
            }
            if(detector==null && manager!=null) {
                try {
                // getDefaultSensor(type) normally selects NON wake-up detector.
                // Prefer wake-up variant when the OEM supplies one; batch only
                // if a hardware FIFO exists to avoid waking the CPU each step.
                Sensor wake=manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR,true);
                Sensor ordinary=manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR,false);
                Sensor selected=wake!=null?wake:ordinary;
                if(selected!=null) {
                    int fifo=Math.max(0,selected.getFifoMaxEventCount());
                    int maxReportLatencyUs=selected.isWakeUpSensor()
                            ?(fifo>=128?60000000:(fifo>=16?10000000:0)):0;
                    boolean registered=manager.registerListener(this,selected,
                            SensorManager.SENSOR_DELAY_NORMAL,maxReportLatencyUs,sensorHandler);
                    if(!registered && wake!=null && ordinary!=null && ordinary!=wake) {
                        selected=ordinary;
                        fifo=Math.max(0,selected.getFifoMaxEventCount());
                        registered=manager.registerListener(this,selected,
                                SensorManager.SENSOR_DELAY_NORMAL,0,sensorHandler);
                    }
                    if(registered) {
                        detector=selected;
                        hourlySensorReady=true;
                        StepStore.recordSetup(this,selected.isWakeUpSensor(),fifo);
                    } else {
                        hourlySensorReady=false;
                        getSharedPreferences("ajo",MODE_PRIVATE).edit()
                                .putString("hourly_error","無法註冊逐步感測器").apply();
                    }
                } else {
                    hourlySensorReady=false;
                    getSharedPreferences("ajo",MODE_PRIVATE).edit()
                            .putString("hourly_error","手機未提供逐步感測器").apply();
                }
                } catch(Exception detectorError) {
                    // An optional hourly sensor must NEVER stop the daily counter.
                    hourlySensorReady=false;
                    getSharedPreferences("ajo",MODE_PRIVATE).edit()
                            .putString("hourly_error",detectorError.getClass().getSimpleName()).apply();
                }
            }
            if(!sensorReady) {
                getSharedPreferences("ajo",MODE_PRIVATE).edit().putString("last_error","無法註冊計步感測器").apply();
                stopSelf();return START_NOT_STICKY;
            }
            try(StepStore store=new StepStore(this)) { store.ensureToday(); }
            BootReceiver.scheduleMidnight(this);
            StepWidget.updateAll(this);
            return START_STICKY;
        } catch(Exception e) {
            getSharedPreferences("ajo",MODE_PRIVATE).edit()
                .putString("last_error",e.getClass().getSimpleName()).apply();
            stopSelf();return START_NOT_STICKY;
        }
    }
    private Notification notification() {
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent pi=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("🐾 ㄚ喬計步器")
                .setContentText("硬體計步器正在安靜地記錄步數")
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }
    @Override public void onSensorChanged(SensorEvent event) {
        if(event.values.length==0)return;
        if(event.sensor.getType()==Sensor.TYPE_STEP_DETECTOR) {
            if(event.values[0]>0f) {
                long lagNs=SystemClock.elapsedRealtimeNanos()-event.timestamp;
                if(event.timestamp>0 && lagNs>=0 && lagNs<=7L*86400000000000L) {
                    long lagMs=lagNs/1000000L;
                    long eventWallMs=System.currentTimeMillis()-lagMs;
                    pendingSteps.add(new StepStore.DetectorSample(
                            event.timestamp,eventWallMs,lagMs));
                    if(pendingSteps.size()>=64)flushDetector();
                    else if(pendingSteps.size()==1 && sensorHandler!=null)
                        sensorHandler.postDelayed(scheduledFlush,4000);
                }
            }
            return;
        }
        if(event.sensor.getType()!=Sensor.TYPE_STEP_COUNTER)return;
        long raw=(long)event.values[0];
        try {
            long previousToday;
            try(StepStore store=new StepStore(this)) { previousToday=store.day(LocalDate.now()); }
            long today=StepStore.record(this,raw,event.timestamp);
            StepGoals.notifyReached(this,previousToday,today);
            long now=SystemClock.elapsedRealtime();
            if(now-lastUiUpdate>=7000) {
                lastUiUpdate=now;
                StepWidget.updateAll(this);
            }
        } catch(Exception counterError) {
            // Keep the foreground service and sensor registration alive.
            // A later sample can still be saved if SQLite temporarily failed.
            getSharedPreferences("ajo",MODE_PRIVATE).edit()
                    .putString("last_error",counterError.getClass().getSimpleName())
                    .putLong("last_error_at",System.currentTimeMillis()).apply();
        }
    }
    private void flushDetector() {
        if(sensorHandler!=null)sensorHandler.removeCallbacks(scheduledFlush);
        if(pendingSteps.isEmpty())return;
        ArrayList<StepStore.DetectorSample> batch=new ArrayList<>(pendingSteps);
        pendingSteps.clear();
        try {
            StepStore.recordDetectorBatch(this,batch);
            lastFlushMs=SystemClock.elapsedRealtime();
        } catch(Exception e) {
            getSharedPreferences("ajo",MODE_PRIVATE).edit()
                    .putString("hourly_error",e.getClass().getSimpleName()).apply();
        }
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy) {}
    @Override public void onDestroy() {
        if(manager!=null)manager.unregisterListener(this);
        if(sensorHandler!=null && sensorThread!=null) {
            sensorHandler.removeCallbacks(scheduledFlush);
            final HandlerThread thread=sensorThread;
            sensorHandler.post(()->{
                flushDetector();
                thread.quitSafely();
            });
        }
        if(counterThread!=null)counterThread.quitSafely();
        try { StepStore.recordStop(this); } catch(Exception ignored) {}
        sensorReady=false;hourlySensorReady=false;running=false;
        StepWidget.updateAll(this);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onTaskRemoved(Intent rootIntent) {
        // FGS continues when the user only removes the activity from Recents.
        super.onTaskRemoved(rootIntent);
    }
}
