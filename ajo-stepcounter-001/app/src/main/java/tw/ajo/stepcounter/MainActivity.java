package tw.ajo.stepcounter;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowInsets;
import android.text.InputType;
import android.widget.EditText;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.Space;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One offline, dependency-free Activity. No location/network permission needed. */
public final class MainActivity extends Activity {
    private static final int PURPLE=Color.rgb(111,59,181);
    private static final int INK=Color.rgb(56,41,67);
    private static final int MUTED=Color.rgb(101,81,116);
    private static final int PINK=Color.rgb(255,170,199);
    private static final int CREAM=Color.rgb(255,217,90);
    private static final int YELLOW=Color.rgb(255,212,63);
    private static final int MINT=Color.rgb(117,220,184);
    private static final int LILAC=Color.rgb(191,156,246);
    private static final int WHITE=Color.WHITE;
    private static final int ACTIVITY_REQ=100, NOTICE_REQ=101,EXPORT_REQ=102, IMPORT_REQ=103;

    private LinearLayout container;
    private LinearLayout content;
    private LinearLayout nav;
    private ScrollView scroller;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private int tab=0;
    private YearMonth month=YearMonth.now();
    private LocalDate selectedDay=LocalDate.now();
    private int detailReturnTab=1;
    private int detailReturnScroll=0;
    private long lastToday=-1;
    private String lastStatus="";
    private LocalDate lastDate=LocalDate.now();
    private final Runnable refresh=new Runnable() {
        @Override public void run() {
            if(tab==0) {
                try(StepStore s=new StepStore(MainActivity.this)) {
                    long current=s.day(LocalDate.now());
                    String status=statusText();
                    if(current!=lastToday||!status.equals(lastStatus)||!lastDate.equals(LocalDate.now())) render();
                } catch(Exception ignored) {}
            }
            handler.postDelayed(this,3000);
        }
    };

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.rgb(255,249,248));
        getWindow().setNavigationBarColor(Color.rgb(255,249,248));
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        buildShell();render();
        if(!hasSensor()) toast("找不到硬體計步器");
        else requestActivityIfNeeded();
    }
    @Override public void onResume() {
        super.onResume();
        if(StepService.enabled(this)&&hasActivityPermission()) StepService.start(this);
        handler.removeCallbacks(refresh);
        handler.postDelayed(refresh,1000);
        if(content!=null) render();
    }
    @Override public void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }
    private boolean hasSensor() {
        SensorManager s=(SensorManager)getSystemService(SENSOR_SERVICE);
        return s!=null && s.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)!=null;
    }
    private boolean hasActivityPermission() {
        return checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)==PackageManager.PERMISSION_GRANTED;
    }
    private void requestActivityIfNeeded() {
        if(!hasActivityPermission()) {
            requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION},ACTIVITY_REQ);
        } else {
            if(!StepService.enabled(this)) {
                // First install starts recording; a user-chosen pause is respected.
                boolean opened=getSharedPreferences("ajo",MODE_PRIVATE).getBoolean("initialized",false);
                if(!opened) {
                    getSharedPreferences("ajo",MODE_PRIVATE).edit().putBoolean("initialized",true).apply();
                    StepService.setEnabled(this,true);
                    StepService.start(this);
                }
            }
            requestNotificationsIfNeeded();
        }
    }
    private void requestNotificationsIfNeeded() {
        // Do not request notification permission before the user actually enables a reminder.
        if(StepGoals.list(this).isEmpty())return;
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences("ajo",MODE_PRIVATE).getBoolean("notifications_asked",false)) {
            getSharedPreferences("ajo",MODE_PRIVATE).edit().putBoolean("notifications_asked",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTICE_REQ);
        }
    }
    @Override public void onRequestPermissionsResult(int code,String[] perms,int[] results) {
        super.onRequestPermissionsResult(code,perms,results);
        if(code==ACTIVITY_REQ) {
            if(hasActivityPermission()) {
                getSharedPreferences("ajo",MODE_PRIVATE).edit().putBoolean("initialized",true).apply();
                StepService.setEnabled(this,true);
                StepService.start(this);
                requestNotificationsIfNeeded();
            } else toast("未授權身體活動，無法讀取硬體步數");
        }
        render();
    }
    private int dp(float size) { return (int)(getResources().getDisplayMetrics().density*size+0.5f); }
    private GradientDrawable bg(int fill,int radius,int border) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);d.setCornerRadius(dp(radius));
        if(border!=0)d.setStroke(dp(1),border);
        return d;
    }
    private TextView text(String value,float size,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(value);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setIncludeFontPadding(true);
        return t;
    }
    private void add(LinearLayout parent,View child,int w,int h) {
        parent.addView(child,new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h)));
    }
    private void gap(LinearLayout parent,int height) {
        Space s=new Space(this);add(parent,s,1,height);
    }
    private LinearLayout row() {
        LinearLayout r=new LinearLayout(this);r.setOrientation(LinearLayout.HORIZONTAL);r.setGravity(Gravity.CENTER_VERTICAL);return r;
    }
    private LinearLayout col() {
        LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);return c;
    }
    private LinearLayout card(int color) {
        LinearLayout c=col();
        c.setPadding(dp(18),dp(17),dp(18),dp(17));
        c.setBackground(bg(color,24,0));
        return c;
    }
    private void fullCard(LinearLayout c) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.bottomMargin=dp(14);content.addView(c,p);
    }
    private Button btn(String label,int background,boolean accent,Runnable click) {
        Button b=new Button(this);
        b.setText(label);b.setAllCaps(false);b.setTextSize(14);
        b.setTextColor(accent?WHITE:PURPLE);
        b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setPadding(dp(10),0,dp(10),0);
        b.setMinHeight(0);b.setMinimumHeight(0);
        b.setBackground(bg(background,18,0));
        b.setHapticFeedbackEnabled(true);
        b.setOnClickListener(v->{
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            click.run();
        });
        return b;
    }
    private void buildShell() {
        container=col();container.setBackgroundColor(Color.rgb(255,251,246));
        container.setPadding(dp(18),dp(12),dp(18),dp(8));
        if(Build.VERSION.SDK_INT>=30) {
            // Android 15+ and ColorOS may force edge-to-edge even if a theme does not request it.
            getWindow().setDecorFitsSystemWindows(false);
            container.setOnApplyWindowInsetsListener((view,insets)->{
                android.graphics.Insets safe=insets.getInsets(
                        WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                view.setPadding(dp(18)+safe.left,dp(12)+safe.top,
                        dp(18)+safe.right,dp(8)+safe.bottom);
                return insets;
            });
        }
        setContentView(container);
        if(Build.VERSION.SDK_INT>=30) container.requestApplyInsets();
        LinearLayout header=row();
        TextView title=text("🐾 ㄚ喬計步器",22,PURPLE,true);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(52),1));
        TextView v=text("006",12,MUTED,false);
        LinearLayout.LayoutParams versionParams=new LinearLayout.LayoutParams(-2,-2);
        versionParams.rightMargin=dp(8);
        header.addView(v,versionParams);
        Button gear=btn("⚙",LILAC,false,()->{
            tab=3;render();scroller.smoothScrollTo(0,0);
        });
        gear.setTextSize(25);
        gear.setContentDescription("設定步數提醒");
        header.addView(gear,new LinearLayout.LayoutParams(dp(46),dp(46)));
        add(container,header,-1,-2);
        scroller=new ScrollView(this);scroller.setFillViewport(false);scroller.setVerticalScrollBarEnabled(false);
        content=col();content.setPadding(0,dp(10),0,dp(4));
        scroller.addView(content);
        container.addView(scroller,new LinearLayout.LayoutParams(-1,0,1));
        nav=row();nav.setPadding(0,dp(8),0,dp(12));
        add(container,nav,-1,-2);
    }
    private void render() {
        if(content==null)return;
        int oldScroll=scroller.getScrollY();
        content.removeAllViews();
        if(tab==0) home();
        else if(tab==1) history();
        else if(tab==2) backup();
        else if(tab==4) detail();
        else settings();
        nav.setVisibility(tab==4?View.GONE:View.VISIBLE);
        nav.removeAllViews();
        String[] names={"今日","歷史紀錄","備份"};
        for(int i=0;i<names.length;i++) {
            final int dest=i;
            Button b=btn(names[i],tab==i?PURPLE:LILAC,tab==i,()->{
                tab=dest;month=YearMonth.now();render();scroller.smoothScrollTo(0,0);
            });
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(47),1);
            if(i>0)params.leftMargin=dp(8);
            nav.addView(b,params);
        }
        if(tab==0) scroller.post(()->scroller.scrollTo(0,Math.min(oldScroll,dp(1000))));
        lastDate=LocalDate.now();
        try(StepStore s=new StepStore(this)) {
            lastToday=s.day(LocalDate.now());lastStatus=statusText();
        }
    }
    private String fmt(long number) { return NumberFormat.getIntegerInstance(Locale.TAIWAN).format(number); }
    private String statusText() {
        if(!hasActivityPermission())return "尚未取得身體活動權限";
        if(!StepService.enabled(this))return "目前已暫停記錄";
        if(StepService.running&&StepService.sensorReady)return "硬體計步器記錄中";
        return "背景紀錄未啟動，請重新啟動";
    }
    private void home() {
        LocalDate today=LocalDate.now();
        long steps,week,mon,updated,unknownAcrossDays;
        String warning;
        try(StepStore s=new StepStore(this)) {
            steps=s.day(today);
            week=s.sum(today.minusDays(6),today);
            mon=s.sum(today.withDayOfMonth(1),today);
            updated=s.lastSample(); warning=s.warningDate();
            unknownAcrossDays=s.diagnostics(today).getOrDefault("unknown_calendar_day_steps",0L);
        }
        LinearLayout hero=card(YELLOW);
        TextView date=text(today.getMonthValue()+"月"+today.getDayOfMonth()+"日 · 今天",15,PURPLE,true);
        date.setGravity(Gravity.CENTER);add(hero,date,-1,34);
        // Dedicated vector-drawn chunky numerals. No dependency on the phone's font selection.
        CuteStepNumberView number=new CuteStepNumberView(this);
        number.setSteps(steps);
        add(hero,number,-1,112);
        TextView unit=text("步",18,PURPLE,true);unit.setGravity(Gravity.CENTER);add(hero,unit,-1,30);
        gap(hero,8);
        TextView status=text("● "+statusText(),13,StepService.running&&StepService.sensorReady?Color.rgb(28,105,78):MUTED,false);
        status.setGravity(Gravity.CENTER);add(hero,status,-1,34);
        TextView last=text(updated>0
                ? "最後計步器回報 "+new java.text.SimpleDateFormat("MM/dd HH:mm",Locale.TAIWAN)
                    .format(new java.util.Date(updated))
                : "尚未收到累積計步器回報",11,MUTED,false);
        last.setGravity(Gravity.CENTER);add(hero,last,-1,27);
        if(unknownAcrossDays>0) {
            TextView note=text("跨日無法確認 "+fmt(unknownAcrossDays)+" 步（未強制分配日期）",
                    12,PURPLE,true);
            note.setGravity(Gravity.CENTER);add(hero,note,-1,32);
        }
        fullCard(hero);

        LinearLayout stats=row();
        LinearLayout left=metric("最近 7 天",fmt(week)+" 步",LILAC);
        LinearLayout right=metric("本月累計",fmt(mon)+" 步",PINK);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        lp.rightMargin=dp(6);stats.addView(left,lp);
        LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,-2,1);
        rp.leftMargin=dp(6);stats.addView(right,rp);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,-2);
        sp.bottomMargin=dp(14);content.addView(stats,sp);

        LinearLayout graph=card(WHITE);
        TextView label=text("最近七天的小腳印",17,INK,true);
        add(graph,label,-1,34);
        long max=1;
        long[] vals=new long[7];
        for(int i=0;i<7;i++) {
            try(StepStore s=new StepStore(this)) { vals[i]=s.day(today.minusDays(6-i));}
            max=Math.max(max,vals[i]);
        }
        LinearLayout bars=row();bars.setGravity(Gravity.BOTTOM);
        for(int i=0;i<7;i++) {
            LinearLayout column=col();column.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,dp(122),1);
            if(i>0)cp.leftMargin=dp(4);
            bars.addView(column,cp);
            LocalDate chosen=today.minusDays(6-i);
            column.setClickable(true);
            column.setHapticFeedbackEnabled(true);
            column.setContentDescription(chosen.getMonthValue()+"月"+chosen.getDayOfMonth()+"日，"+
                    fmt(vals[i])+" 步，點選查看每小時步數");
            column.setOnClickListener(v->{
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                openDay(chosen,0);
            });
            TextView value=text(vals[i]>0?fmt(vals[i]):"·",10,MUTED,false);
            value.setGravity(Gravity.CENTER);add(column,value,-1,23);
            Space spacer=new Space(this);column.addView(spacer,new LinearLayout.LayoutParams(1,0,1));
            View bar=new View(this);
            bar.setBackground(bg(i==6?Color.rgb(231,83,145):Color.rgb(141,98,215),8,0));
            add(column,bar,17,vals[i]==0?5:Math.max(9,(int)(75.0*vals[i]/max)));
            gap(column,4);
            LocalDate day=today.minusDays(6-i);
            TextView dayLabel=text(day.getDayOfMonth()+"",11,MUTED,false);
            dayLabel.setGravity(Gravity.CENTER);add(column,dayLabel,-1,23);
        }
        add(graph,bars,-1,-2);
        fullCard(graph);

    }
    private LinearLayout metric(String name,String value,int color) {
        LinearLayout c=card(color);
        TextView a=text(name,13,MUTED,false);add(c,a,-1,25);
        TextView b=text(value,20,INK,true);
        b.setSingleLine(true);b.setTextSize(19);add(c,b,-1,32);
        return c;
    }
    private void toggleTracking() {
        if(!hasActivityPermission()) {
            requestActivityIfNeeded();return;
        }
        if(!hasSensor()){toast("找不到硬體計步器");return;}
        if(StepService.enabled(this)&&StepService.running&&StepService.sensorReady) {
            StepService.setEnabled(this,false);StepService.stop(this);
            StepStore.clearBaseline(this);
            toast("計步已暫停");
        } else {
            StepService.setEnabled(this,true);
            StepService.start(this);
            toast("已要求啟用計步");
        }
        render();
    }
    private void history() {
        LocalDate now=LocalDate.now();
        long week;
        try(StepStore s=new StepStore(this)){week=s.sum(now.minusDays(6),now);}
        LinearLayout top=card(LILAC);
        add(top,text("近七天總步數",15,MUTED,false),-1,28);
        add(top,text(fmt(week)+" 步",27,INK,true),-1,40);
        fullCard(top);

        LinearLayout chooser=row();
        Button previous=btn("‹ 上個月",PINK,false,()->{month=month.minusMonths(1);render();});
        chooser.addView(previous,new LinearLayout.LayoutParams(0,dp(46),1));
        TextView center=text(month.getYear()+"年 "+month.getMonthValue()+"月",17,INK,true);
        center.setGravity(Gravity.CENTER);
        chooser.addView(center,new LinearLayout.LayoutParams(0,dp(46),1.35f));
        Button next=btn("下個月 ›",PINK,false,()->{month=month.plusMonths(1);render();});
        next.setEnabled(!month.equals(YearMonth.now()));
        chooser.addView(next,new LinearLayout.LayoutParams(0,dp(46),1));
        LinearLayout.LayoutParams chp=new LinearLayout.LayoutParams(-1,-2);chp.bottomMargin=dp(12);
        content.addView(chooser,chp);

        long total;
        try(StepStore s=new StepStore(this)){
            total=s.sum(month.atDay(1),month.atEndOfMonth());
        }
        LinearLayout summary=card(CREAM);
        TextView title=text("本頁月份累計",14,MUTED,false);add(summary,title,-1,26);
        TextView totalText=text(fmt(total)+" 步",28,INK,true);add(summary,totalText,-1,42);
        fullCard(summary);

        LinearLayout days=card(WHITE);
        add(days,text("每日紀錄",17,INK,true),-1,38);
        boolean any=false;
        try(StepStore s=new StepStore(this)) {
            for(int date=month.lengthOfMonth();date>=1;date--) {
                LocalDate d=month.atDay(date);
                if(d.isAfter(now))continue;
                boolean recorded=s.hasDay(d);
                long count=recorded?s.day(d):0;
                LinearLayout line=row();
                TextView label=text(d.getMonthValue()+"/"+d.getDayOfMonth()+"  週"+weekday(d),14,INK,false);
                line.addView(label,new LinearLayout.LayoutParams(0,dp(46),1));
                TextView value=text(recorded?fmt(count)+" 步":"未記錄",15,count>0?PURPLE:MUTED,count>0);
                value.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
                add(line,value,-2,46);
                line.setClickable(true);
                line.setHapticFeedbackEnabled(true);
                line.setContentDescription(d.getMonthValue()+"月"+d.getDayOfMonth()+"日，"+
                        (recorded?fmt(count)+"步":"未記錄")+", 點選查看單日詳情");
                line.setOnClickListener(v->{
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    openDay(d,1);
                });
                add(days,line,-1,-2);
                any=true;
            }
        }
        if(!any)add(days,text("這個月份還沒有紀錄",14,MUTED,false),-1,48);
        fullCard(days);
    }
    private void openDay(LocalDate day,int origin) {
        selectedDay=day;
        detailReturnTab=origin;
        detailReturnScroll=scroller.getScrollY();
        tab=4;
        render();
        scroller.post(()->scroller.scrollTo(0,0));
    }
    private void closeDay() {
        tab=detailReturnTab;
        render();
        int y=detailReturnScroll;
        scroller.post(()->scroller.scrollTo(0,y));
    }
    /** A drill-down only. The source of truth for daily totals stays in 003's days table. */
    private void detail() {
        LocalDate day=selectedDay;
        boolean hasDay,hasHourly,fromV6;
        long total;
        long[] hours;
        Map<String,Long> diag;
        String sensorMode,sensorFifo;
        try(StepStore store=new StepStore(this)) {
            hasDay=store.hasDay(day);
            total=hasDay?store.day(day):0;
            hasHourly=store.hasHourly(day);
            hours=store.hourly(day);
            fromV6=store.inV6Period(day);
            diag=store.diagnostics(day);
            sensorMode=store.sensorMode();
            sensorFifo=store.sensorFifo();
        }
        Button back=btn("‹ 返回"+(detailReturnTab==0?"今日":"歷史紀錄"),LILAC,false,()->closeDay());
        add(content,back,-1,45);
        gap(content,12);

        LinearLayout header=card(YELLOW);
        TextView date=text(day.getYear()+"年 "+day.getMonthValue()+"月"+day.getDayOfMonth()+"日",20,PURPLE,true);
        date.setGravity(Gravity.CENTER);add(header,date,-1,40);
        TextView label=text("當日總步數",14,INK,false);
        label.setGravity(Gravity.CENTER);add(header,label,-1,28);
        CuteStepNumberView number=new CuteStepNumberView(this);
        number.setSteps(total);
        add(header,number,-1,88);
        TextView suffix=text(hasDay?"步":"沒有每日步數紀錄",14,INK,true);
        suffix.setGravity(Gravity.CENTER);add(header,suffix,-1,32);
        fullCard(header);

        LinearLayout chartCard=card(WHITE);
        TextView chartTitle=text("每小時步數波型圖",18,PURPLE,true);
        add(chartCard,chartTitle,-1,38);
        long knownSum=0;
        for(long recorded:hours)knownSum+=recorded;
        long unknown=HourlyMath.unknown(total,hours);
        if(hasHourly) {
            HourlyWaveView wave=new HourlyWaveView(this);
            wave.setHourly(hours);
            add(chartCard,wave,-1,232);
            TextView count=text("已歸入時段 "+fmt(knownSum)+" 步",14,INK,true);
            add(chartCard,count,-1,35);
            TextView unallocated=text("無法確認時段 "+fmt(unknown)+" 步",14,PURPLE,true);
            add(chartCard,unallocated,-1,34);
            if(knownSum>total) {
                TextView mismatch=text("分時紀錄比每日總步數多，感測器資料不一致；請以每日總步數為準。",12,MUTED,false);
                add(chartCard,mismatch,-1,-2);
                gap(chartCard,8);
            }
            TextView caveat=text("006 以感測器的實際時間區間判斷重疊步數，避免直接相加造成重複，也避免同小時不同區間只取最大值而漏算。仍無法確認時段的步數不會硬塞進圖表。",12,MUTED,false);
            caveat.setLineSpacing(dp(2),1f);add(chartCard,caveat,-1,-2);
        } else {
            TextView empty=text("這一天尚未有每小時步數資料",16,INK,true);
            empty.setGravity(Gravity.CENTER);add(chartCard,empty,-1,70);
            TextView why=text("004 開始有逐時紀錄，005 增加累積計步輔助，006 改用時間區間去重並加上診斷。更早的舊紀錄不能回推出精確時間。",13,MUTED,false);
            why.setLineSpacing(dp(3),1f);add(chartCard,why,-1,-2);
            if(hasDay && total>0) {
                gap(chartCard,8);
                TextView missing=text("無法確認時段 "+fmt(total)+" 步",14,PURPLE,true);
                add(chartCard,missing,-1,34);
            }
            if(day.equals(LocalDate.now()) && !StepService.hourlySensorReady) {
                gap(chartCard,10);
                TextView status=text("時段感測器尚未啟動；每日計步仍維持原有方式。",12,PURPLE,false);
                add(chartCard,status,-1,-2);
            }
        }
        fullCard(chartCard);
        if(hasHourly) {
            LinearLayout lines=card(LILAC);
            infoRow(lines,"24 小時步數明細",
                    "006 依據逐步事件的時間戳記，扣除每個累積計步區間已涵蓋的步數，再補入缺少的步數；兩個不重疊的區間不會被錯誤合併。跨小時或缺少起點的區間仍保留為未分配。");
            gap(lines,7);
            for(int at=0;at<24;at+=2) {
                LinearLayout row=row();
                for(int side=0;side<2;side++) {
                    int h=at+side;
                    LinearLayout segment=row();
                    segment.setPadding(dp(8),0,dp(8),0);
                    segment.setBackground(bg(side==0?WHITE:PINK,13,0));
                    TextView when=text(String.format(Locale.TAIWAN,"%02d時",h),12,MUTED,false);
                    segment.addView(when,new LinearLayout.LayoutParams(0,dp(41),1));
                    TextView steps=text(fmt(hours[h])+" 步",13,INK,true);
                    steps.setGravity(Gravity.CENTER_VERTICAL|Gravity.RIGHT);
                    add(segment,steps,-2,41);
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(41),1);
                    if(side==0)lp.rightMargin=dp(4);
                    else lp.leftMargin=dp(4);
                    row.addView(segment,lp);
                }
                LinearLayout.LayoutParams lineParams=new LinearLayout.LayoutParams(-1,-2);
                lineParams.bottomMargin=dp(6);
                lines.addView(row,lineParams);
            }
            fullCard(lines);
        }
        if(fromV6) {
            LinearLayout diagnosis=card(WHITE);
            add(diagnosis,text("006 感測器診斷",17,PURPLE,true),-1,36);
            if(day.equals(LocalDate.now())) {
                infoRow(diagnosis,"目前逐步感測器",
                        sensorMode+(sensorFifo.isEmpty()?"":"，硬體緩衝 "+sensorFifo+" 筆"));
            }
            long det=diag.getOrDefault("detector_events",0L);
            long lag=diag.getOrDefault("detector_max_lag_ms",0L);
            long late=diag.getOrDefault("detector_lag_over_30s",0L);
            infoRow(diagnosis,"已收到逐步事件",
                    fmt(det)+" 次；最大延遲 "+fmt(lag/1000L)+" 秒；延遲超過 30 秒 "+fmt(late)+" 次");
            long counter=diag.getOrDefault("counter_events",0L);
            long eligible=diag.getOrDefault("counter_eligible_steps",0L);
            infoRow(diagnosis,"累積計步器回報",
                    fmt(counter)+" 次；有時間依據的增量 "+fmt(eligible)+" 步（已與逐步事件去重）");
            long cross=diag.getOrDefault("unknown_cross_hour",0L);
            long base=diag.getOrDefault("unknown_baseline",0L);
            long reboot=diag.getOrDefault("unknown_reboot",0L);
            long implausible=diag.getOrDefault("unknown_cadence",0L);
            infoRow(diagnosis,"無法分配的已知原因",
                    "跨小時 "+fmt(cross)+" 步；缺少連續基準 "+fmt(base)+
                    " 步；重開機 "+fmt(reboot)+" 步；時間異常 "+fmt(implausible)+" 步");
            long wakes=diag.getOrDefault("wakeup_registration",0L);
            long normal=diag.getOrDefault("regular_registration",0L);
            long stops=diag.getOrDefault("service_stop",0L);
            infoRow(diagnosis,"背景服務狀況",
                    "喚醒型註冊 "+fmt(wakes)+" 次；一般型註冊 "+fmt(normal)+
                    " 次；服務停止 "+fmt(stops)+" 次");
            TextView help=text("以上為新版開始記錄的診斷，並非已遺失步數的證明。若手機不提供喚醒型感測器，仍會使用原本的硬體感測器。",12,MUTED,false);
            help.setLineSpacing(dp(2),1f);
            add(diagnosis,help,-1,-2);
            fullCard(diagnosis);
        }
        gap(content,12);
    }

    private String weekday(LocalDate d) {
        return "一二三四五六日".substring(d.getDayOfWeek().getValue()-1,d.getDayOfWeek().getValue());
    }
    private void backup() {
        LinearLayout intro=card(PINK);
        add(intro,text("我的步數日記",20,INK,true),-1,42);
        infoRow(intro,"備份與資料保存",
                "所有步數只存放在這支手機的 SQLite 資料庫，沒有網路、帳號或雲端。解除安裝或清除 App 資料可能失去紀錄，建議定期匯出 JSON。");
        fullCard(intro);

        LinearLayout export=card(WHITE);
        infoRow(export,"匯出備份",
                "匯出目前資料庫內記錄的每一天步數，並自行選擇儲存位置。建議妥善保管這份 JSON 檔案。");
        gap(export,10);
        Button ex=btn("匯出 JSON 備份",PURPLE,true,()->exportFile());
        add(export,ex,-1,50);
        fullCard(export);

        LinearLayout restore=card(CREAM);
        infoRow(restore,"還原歷史紀錄",
                "注意：還原會取代本機所有已記錄的每日步數，並清除感測器計數基準。還原後從下一次感測器回報重新建立基準，以避免重複計步。操作前請先匯出現有資料。");
        gap(restore,10);
        Button im=btn("選擇 JSON 檔案還原",PURPLE,true,()->confirmImport());
        add(restore,im,-1,50);
        fullCard(restore);
    }
    private void exportFile() {
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.setType("application/json");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE,"ㄚ喬計步器_備份_"+LocalDate.now()+".json");
        startActivityForResult(intent,EXPORT_REQ);
    }
    private void confirmImport() {
        new AlertDialog.Builder(this)
            .setTitle("確定要還原嗎？")
            .setMessage("將用備份檔中的每日步數取代目前的全部紀錄。建議先匯出現有資料。")
            .setPositiveButton("選擇檔案",(d,w)->{
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.setType("*/*");
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.addCategory(Intent.CATEGORY_DEFAULT);
                startActivityForResult(intent,IMPORT_REQ);
            })
            .setNegativeButton("取消",null)
            .show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        try {
            if(request==EXPORT_REQ) {
                String serialized;
                try(StepStore s=new StepStore(this)){serialized=s.backupJson().toString(2);}
                try(OutputStreamWriter writer=new OutputStreamWriter(
                        getContentResolver().openOutputStream(data.getData()),StandardCharsets.UTF_8)) {
                    writer.write(serialized);
                }
                toast("備份完成");
            } else if(request==IMPORT_REQ) {
                StringBuilder sb=new StringBuilder();
                try(InputStream input=getContentResolver().openInputStream(data.getData());
                    BufferedReader reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))) {
                    char[] buffer=new char[4096];int n;int total=0;
                    while((n=reader.read(buffer))!=-1){
                        total+=n;
                        if(total>5_000_000)throw new IllegalStateException("備份檔超過 5 MB");
                        sb.append(buffer,0,n);
                    }
                }
                int count=StepStore.restore(this,sb.toString());
                StepWidget.updateAll(this);
                toast("已還原 "+count+" 天紀錄");
                render();
            }
        } catch(Exception e) {
            new AlertDialog.Builder(this).setTitle("操作未完成")
                .setMessage(e.getMessage()==null?"請檢查檔案":e.getMessage())
                .setPositiveButton("確定",null).show();
        }
    }

    /** Header gear: set arbitrary, ordered daily step milestones. No goals means no alerts. */
    private void settings() {
        LinearLayout intro=card(PINK);
        infoRow(intro,"🐾 我的步數提醒",
                "妳可以自行設定 3000、5000、8000 等任何步數門檻，每個門檻每天只提醒一次。多個目標同時達到會合併通知。");
        fullCard(intro);

        LinearLayout block=card(WHITE);
        add(block,text("每日步數門檻",18,INK,true),-1,36);
        List<Integer> goals=StepGoals.list(this);
        if(goals.isEmpty()) {
            TextView empty=text("還沒有設定提醒",14,MUTED,false);
            add(block,empty,-1,33);
        } else {
            for(int i=0;i<goals.size();i++) {
                int goal=goals.get(i);
                LinearLayout item=col();
                item.setPadding(dp(12),dp(11),dp(12),dp(11));
                item.setBackground(bg(i%2==0?LILAC:PINK,17,0));
                TextView label=text("第 "+(i+1)+" 次提醒  •  "+fmt(goal)+" 步",16,INK,true);
                add(item,label,-1,40);
                LinearLayout actions=row();
                Button edit=btn("修改",WHITE,false,()->editGoal(goal));
                Button remove=btn("刪除",WHITE,false,()->removeGoal(goal));
                LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,dp(40),1);
                first.rightMargin=dp(5);actions.addView(edit,first);
                LinearLayout.LayoutParams second=new LinearLayout.LayoutParams(0,dp(40),1);
                second.leftMargin=dp(5);actions.addView(remove,second);
                add(item,actions,-1,40);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
                params.bottomMargin=dp(10);block.addView(item,params);
            }
        }
        Button addGoal=btn("＋ 新增提醒步數",PURPLE,true,()->editGoal(0));
        add(block,addGoal,-1,49);
        fullCard(block);

        LinearLayout recording=card(LILAC);
        infoRow(recording,"可靠記錄小提醒",
                "硬體 STEP_COUNTER 提供累積數值，首次啟用時會建立基準，安裝前的步數不會補入。當 ColorOS 限制背景執行、強制停止、關機或暫停計步時，步數可能無法補回。跨午夜的延遲事件也可能無法完全精確切分到兩天。請定期備份紀錄。");
        gap(recording,9);
        TextView status=text("● "+statusText(),14,
                StepService.running&&StepService.sensorReady?Color.rgb(22,96,70):INK,true);
        add(recording,status,-1,32);
        gap(recording,9);
        Button track=btn(!StepService.enabled(this)?"開始計步":
                        StepService.running&&StepService.sensorReady?"暫停記錄":"重新啟動記錄",
                PURPLE,true,()->toggleTracking());
        add(recording,track,-1,47);
        fullCard(recording);

        LinearLayout notifications=card(CREAM);
        infoRow(notifications,"通知方式",
                "背景計步需要 Android 要求的靜音、低干擾服務通知。只有達到妳設定的門檻時才會另發提醒；如果通知權限被拒絕，就不會收到達標提醒。");
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            gap(notifications,9);
            Button allow=btn("允許達標提醒通知",PURPLE,true,()->{
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTICE_REQ);
            });
            add(notifications,allow,-1,46);
        }
        fullCard(notifications);
        Button back=btn("‹ 返回今日",LILAC,false,()->{
            tab=0;render();scroller.smoothScrollTo(0,0);
        });
        add(content,back,-1,48);
        gap(content,12);
    }

    /** Small ⓘ affordance; bulky explanatory paragraphs remain hidden until tapped. */
    private void infoRow(LinearLayout parent,String title,String details) {
        LinearLayout r=row();
        TextView heading=text(title,17,INK,true);
        r.addView(heading,new LinearLayout.LayoutParams(0,dp(44),1));
        Button i=btn("ⓘ",WHITE,false,()->{
            AlertDialog dialog=new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(details)
                    .setPositiveButton("知道了",null)
                    .create();
            dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(v->{
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        dialog.dismiss();
                    }));
            dialog.show();
        });
        i.setTextSize(20);
        i.setContentDescription("查看 "+title+" 的說明");
        r.addView(i,new LinearLayout.LayoutParams(dp(45),dp(42)));
        add(parent,r,-1,-2);
    }
    private void editGoal(int previous) {
        EditText input=new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setTextSize(20);
        input.setTextColor(INK);
        input.setHint("例如 3000 或 5000");
        input.setPadding(dp(20),dp(12),dp(20),dp(12));
        if(previous>0) {
            input.setText(Integer.toString(previous));
            input.selectAll();
        }
        AlertDialog dialog=new AlertDialog.Builder(this)
                .setTitle(previous>0?"修改步數提醒":"新增步數提醒")
                .setMessage("請輸入每天到達幾步時提醒妳（1～200,000 步）。")
                .setView(input)
                .setPositiveButton("儲存",null)
                .setNegativeButton("取消",null)
                .create();
        dialog.setOnShowListener(ignored->{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                int goal;
                try {goal=Integer.parseInt(input.getText().toString().trim());}
                catch(Exception e){input.setError("請輸入正確的步數");return;}
                if(goal<1||goal>200000) {
                    input.setError("步數必須介於 1～200,000");return;
                }
                List<Integer> updated=new ArrayList<>(StepGoals.list(this));
                if(previous>0)updated.remove(Integer.valueOf(previous));
                if(updated.contains(goal)){input.setError("這個步數已經設定過了");return;}
                updated.add(goal);
                if(!StepGoals.save(this,updated)){
                    input.setError("最多可設定 30 個不重複的步數");return;
                }
                dialog.dismiss();
                requestNotificationsIfNeeded();
                render();
                toast("已儲存 "+fmt(goal)+" 步的提醒");
            });
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                dialog.dismiss();
            });
        });
        dialog.show();
    }
    private void removeGoal(int goal) {
        AlertDialog dialog=new AlertDialog.Builder(this)
                .setTitle("刪除這個提醒？")
                .setMessage("將不再於 "+fmt(goal)+" 步時發送提醒。")
                .setPositiveButton("刪除",null)
                .setNegativeButton("取消",null)
                .create();
        dialog.setOnShowListener(ignored->{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                List<Integer> updated=new ArrayList<>(StepGoals.list(this));
                updated.remove(Integer.valueOf(goal));
                if(StepGoals.save(this,updated)) {
                    dialog.dismiss();render();toast("已刪除提醒");
                } else toast("儲存失敗，請再試一次");
            });
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v->{
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                dialog.dismiss();
            });
        });
        dialog.show();
    }
    @Override public void onBackPressed() {
        if(tab==4) closeDay();
        else if(tab==3){tab=0;render();scroller.smoothScrollTo(0,0);}
        else super.onBackPressed();
    }
    private void toast(String str) { Toast.makeText(this,str,Toast.LENGTH_LONG).show(); }
}
