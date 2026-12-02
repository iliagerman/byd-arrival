package local.byd.arrival;

import android.app.*;
import android.content.*;
import android.net.*;
import android.net.wifi.WifiInfo;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class AppRuntime {
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    static final AtomicBoolean BUSY=new AtomicBoolean();
    private static BydApi api;
    static List<Actions.Custom> customs(Context c) { return Actions.parse(prefs(c).getString("customActions","[]")); }
    static void setCustoms(Context c,List<Actions.Custom> customs) { prefs(c).edit().putString("customActions",Actions.toJson(customs)).apply(); }
    /**
     * What the proximity trigger runs after unlocking. Default: Start car. That puts the car in remote mode, where BYD
     * asks for the key before you can drive, even after another unlock; Unlock alone avoids that.
     */
    static String arrivalAction(Context c) { return prefs(c).getString("arrivalAction",Actions.DEFAULT_ARRIVAL); }
    /** What runs when you walk away after an auto-start. Default: Close & lock. Empty: nothing. */
    static String leaveAction(Context c) { return prefs(c).getString("leaveAction","SECURE"); }
    /**
     * Widget buttons, in order (up to ten). Until you choose: Start car, Turn off, Unlock, Lock, Close & lock. Older
     * versions kept a separate main button; it becomes the first button.
     */
    static List<String> widgetTiles(Context c) {
        SharedPreferences prefs=prefs(c);
        if(prefs.contains("widgetMain")) {
            List<String> tiles=new ArrayList<>(List.of(prefs.getString("widgetMain","START")));
            for(String code:prefs.getString("widgetTiles","").split(",")) if(!code.isEmpty() && !tiles.contains(code)) tiles.add(code);
            prefs.edit().putString("widgetTiles",String.join(",",tiles)).remove("widgetMain").apply();
        }
        String saved=prefs.getString("widgetTiles","START,CLOSEAIR,OPENDOOR,LOCKDOOR,SECURE");
        return saved.isEmpty()?List.of():Arrays.asList(saved.split(","));
    }
    static ClimatePlan climatePlan(Context c) {
        String saved=prefs(c).getString("climatePlan",null);
        return saved==null?ClimatePlan.defaults():ClimatePlan.parse(saved);
    }
    static int fireMetres(Context c) { return prefs(c).getInt("fireMetres",AutoStartSettings.DEFAULT_START); }
    static int rearmMetres(Context c) { return prefs(c).getInt("rearmMetres",AutoStartSettings.DEFAULT_REARM); }
    static int cooldownMinutes(Context c) { return prefs(c).getInt("cooldownMinutes",AutoStartSettings.DEFAULT_MINUTES); }
    /** Abroad mode, switched by hand: tracking pauses, with no auto-start, no requests to BYD and no restarts. */
    static boolean abroad(Context c) { return prefs(c).getBoolean("abroad",false); }
    /** Beyond this distance from the car a reading is an error and tracking restarts. Saved under "abroadKm", its first name. */
    static int restartKm(Context c) { return prefs(c).getInt("abroadKm",AutoStartSettings.DEFAULT_RESTART_KM); }
    /** The car's last position read from BYD, kept so a pause can measure the distance without asking BYD. */
    static void saveCar(Context c,double latitude,double longitude) {
        prefs(c).edit().putString("carLatitude",Double.toString(latitude)).putString("carLongitude",Double.toString(longitude)).apply();
    }
    /** null before the car's position was ever read. */
    static double[] savedCar(Context c) {
        SharedPreferences p=prefs(c);
        if(!p.contains("carLatitude")) return null;
        return new double[]{Double.parseDouble(p.getString("carLatitude","")),Double.parseDouble(p.getString("carLongitude",""))};
    }
    static int intervalSeconds(Context c) { return prefs(c).getInt("intervalSeconds",AutoStartSettings.DEFAULT_SECONDS); }
    static int wifiSignal(Context c) { return prefs(c).getInt("wifiSignal",AutoStartSettings.DEFAULT_WIFI_SIGNAL); }
    static void saveAutoStart(Context c,AutoStartSettings values) {
        prefs(c).edit().putInt("fireMetres",values.start).putInt("rearmMetres",values.rearm).putInt("cooldownMinutes",values.minutes).apply();
    }
    /** The A/C on button's temperature. Older versions allowed 15–16 °C, which the car refuses, so those become 17. */
    static int acOnTemperature(Context c) { return ClimatePlan.clamp(prefs(c).getInt("temperature",21),ClimatePlan.MIN_AC,ClimatePlan.MAX_AC); }
    static int engineMinutes(Context c) { return prefs(c).getInt("engineMinutes",30); }
    static int icon(String code) {
        switch(code) {
            case "START": return R.drawable.ic_power;
            case "CLOSEAIR": return R.drawable.ic_power_off;
            case "OPENDOOR": return R.drawable.ic_lock_open;
            case "LOCKDOOR": return R.drawable.ic_lock;
            case "SECURE": return R.drawable.ic_secure;
            case "OPENTRUNK": case "CLOSETRUNK": return R.drawable.ic_trunk;
            case "OPENAIR": return R.drawable.ic_ac;
            case "SEAT_DRIVER": case "SEAT_PASSENGER": return R.drawable.ic_seat;
            case "CLOSEWINDOW": return R.drawable.ic_window;
            case "FLASHLIGHTNOWHISTLE": return R.drawable.ic_light;
            case "FINDCAR": return R.drawable.ic_horn;
            default: return R.drawable.ic_play;
        }
    }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings",0); }
    static void clearSession() { api=null; }
    /** Sign-in saves both. Installs signed in before regions existed can only be Israel on the Europe server. */
    static String country(Context c) { return prefs(c).getString("country","IL"); }
    static String server(Context c) { return prefs(c).getString("server","eu"); }
    static BydApi api(Context c) throws Exception {
        if(api==null) {
            JSONObject credentials=new Vault(c).load();
            try(InputStream stream=c.getAssets().open("bangcle_tables.bin")) {
                api=new BydApi(stream.readAllBytes(),credentials.getString("username"),credentials.getString("password"),credentials.getString("pin"),
                    Regions.host(server(c)),country(c),TimeZone.getDefault().getID());
                api.onSessionEnded=code->log(c,"BYD ended the session (code "+code+"), probably a sign-in on another device; signed in again");
                api.onCommandProgress=text->log(c,text);
            }
        }
        return api;
    }
    static void channels(Context c) {
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("monitor","Bluetooth monitoring",NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel("results","Car action results",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static Notification notification(Context c,String text,String channel) {
        channels(c);
        PendingIntent settings=PendingIntent.getActivity(c,0,new Intent(c,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b=new Notification.Builder(c,channel).setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("BYD Arrival").setContentText(text).setContentIntent(settings);
        if(channel.equals("monitor")) {
            PendingIntent stop=PendingIntent.getService(c,2,new Intent(c,MonitorService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            b.setOngoing(true).addAction(new Notification.Action.Builder(null,"Stop automation",stop).build());
        }
        return b.build();
    }
    /**
     * Turns auto-start off on purpose. Only this clears "monitoring", so a restart after a reboot or update
     * still happens after a start that failed (for example with no network yet).
     */
    static void stopMonitoring(Context c) {
        prefs(c).edit().putBoolean("monitoring",false).apply();
        c.stopService(new Intent(c,MonitorService.class));
    }
    /** Updates the status shown in the app and widget, without a notification. */
    static void note(Context c,String message) {
        log(c,"status: "+message);
        prefs(c).edit().putString("status",message).putLong("statusAt",System.currentTimeMillis()).apply();
        ArrivalWidget.updateAll(c);
    }
    /** Wi-Fi network name, or null when the network is not Wi-Fi or its name is hidden (no location permission). */
    static String wifiName(NetworkCapabilities caps) {
        if(caps==null || !(caps.getTransportInfo() instanceof WifiInfo)) return null;
        String name=((WifiInfo)caps.getTransportInfo()).getSSID().replace("\"","");
        return name.equals("<unknown ssid>")?null:name;
    }
    static List<Beacons.Beacon> beacons(Context c) { return Beacons.parse(prefs(c).getString("beacons","[]")); }
    static void setBeacons(Context c,List<Beacons.Beacon> beacons) { prefs(c).edit().putString("beacons",Beacons.toJson(beacons)).apply(); }
    /** How often to listen for the beacons, one of AutoStartSettings.BEACON_SCAN_SECONDS; 0 is nonstop. */
    static int beaconScanSeconds(Context c) { return prefs(c).getInt("beaconScanSeconds",0); }
    static Set<String> trustedWifi(Context c) { return new HashSet<>(prefs(c).getStringSet("trustedWifi",Set.of())); }
    static void setTrustedWifi(Context c,Set<String> names) { prefs(c).edit().putStringSet("trustedWifi",new HashSet<>(names)).apply(); }
    /** Proximity indicator for the app and widget, stamped with the time of the reading it shows (at). */
    static void setProximity(Context c,boolean armed,String distance,long at) {
        prefs(c).edit().putBoolean("proximityArmed",armed).putString("proximityDistance",distance).putLong("proximityAt",at).apply();
        ArrivalWidget.updateAll(c);
    }
    /** Last arm, trigger or ignored-Wi-Fi event with its time, shown in the app so you can see why the state changed. */
    static void proximityEvent(Context c,String text) {
        prefs(c).edit().putString("proximityEvent",text+" · "+android.text.format.DateFormat.format("HH:mm:ss",System.currentTimeMillis())).apply();
        log(c,"event: "+text);
    }
    /** The log files, older first. */
    static List<File> logFiles(Context c) {
        List<File> files=new ArrayList<>();
        for(String name:List.of("readings.old.log","readings.log")) {
            File file=new File(c.getExternalFilesDir(null),name);
            if(file.exists()) files.add(file);
        }
        return files;
    }
    /** The last lines of the log, older file first, for sharing. */
    static String logTail(Context c,int lines) throws IOException {
        List<String> all=new ArrayList<>();
        for(String name:List.of("readings.old.log","readings.log")) {
            File file=new File(c.getExternalFilesDir(null),name);
            if(file.exists()) all.addAll(java.nio.file.Files.readAllLines(file.toPath()));
        }
        return String.join("\n",all.subList(Math.max(0,all.size()-lines),all.size()));
    }
    /**
     * Rolling log of location readings, events and statuses, without coordinates. Readable over ADB at
     * /sdcard/Android/data/local.byd.arrival/files/readings.log; the previous 2 MB is kept in readings.old.log (about 40 hours in all).
     */
    static void log(Context c,String line) {
        File dir=c.getExternalFilesDir(null), file=new File(dir,"readings.log");
        if(file.length()>2*1024*1024 && !file.renameTo(new File(dir,"readings.old.log"))) android.util.Log.w("byd-arrival","Log rotation failed");
        try(FileWriter out=new FileWriter(file,true)) {
            out.write(android.text.format.DateFormat.format("MM-dd HH:mm:ss",System.currentTimeMillis())+" "+line+"\n");
        } catch(IOException error) {
            android.util.Log.w("byd-arrival","Log write failed",error);
        }
    }
    /**
     * Shown next to the icon: armed or not, distance to the car and time of the last reading. Monitoring stopped: "Off".
     * Readings normally arrive every few seconds, so one older than 10 minutes means they stopped, and it says so.
     */
    static String proximityLabel(SharedPreferences p) {
        String distance=p.getString("proximityDistance","Off");
        if(distance.equals("Off")) return distance;
        long at=p.getLong("proximityAt",0);
        String time=android.text.format.DateFormat.format("HH:mm:ss",at).toString();
        if(distance.startsWith("Abroad")) return distance+" · "+time;
        // Paused on a trusted Wi-Fi there are no readings on purpose; the time is when it paused.
        if(!distance.startsWith("Paused") && System.currentTimeMillis()-at>10*60000L) return "No reading since "+time;
        return (p.getBoolean("proximityArmed",false)?"Armed":"Not armed")+" · "+distance+" · "+time;
    }
    static void status(Context c,String message) {
        note(c,message);
        c.getSystemService(NotificationManager.class).notify(12,notification(c,message,"results"));
    }
    /** Credentials saved and a vehicle selected. */
    static boolean ready(Context c) {
        return c.getSharedPreferences("vault",0).contains("ciphertext") && !prefs(c).getString("vin","").isEmpty();
    }
    static String safeError(Exception error) {
        if(error instanceof java.net.SocketTimeoutException) return "Network timeout. Result may be unknown; check car. No retry.";
        if(error instanceof IOException && error.getMessage()!=null &&
            (error.getMessage().startsWith("BYD ") || error.getMessage().startsWith("Command ") || error.getMessage().startsWith("Vehicle ")))
            return error.getMessage();
        if(error instanceof IllegalArgumentException) return error.getMessage();
        if(error instanceof IllegalStateException) return "Save credentials and select a vehicle first.";
        return "Action failed ("+error.getClass().getSimpleName()+"). No retry. Check settings and car.";
    }
    static final Handler MAIN=new Handler(Looper.getMainLooper());
    /**
     * Runs actions (built-in codes or custom ids) once: verifies the stored PIN, then each step, no retries. Automatic
     * actions (retryUnsent) are tried once more after 20 seconds if the network failed before any command was sent.
     * Records the pressed action and its result (busy, ok, fail) for the widget's badge, and in Recent actions with
     * its trigger (App, Widget, Bluetooth, distance, walk-away…).
     */
    static void execute(Context context,List<String> actions,String trigger,boolean automation,boolean retryUnsent,Runnable finished) {
        Context c=context.getApplicationContext();
        if(!BUSY.compareAndSet(false,true)) {
            status(c,"Already running; duplicate ignored.");
            record(c,trigger,actions,History.SKIPPED,"Not sent: another action was still running.");
            finished.run(); return;
        }
        // pref change wakes UI listeners; BUSY is the truth
        prefs(c).edit().putBoolean("busy",true).putString("lastAction",String.join(",",actions)).putString("lastResult","busy").apply();
        IO.execute(()-> {
            PowerManager.WakeLock wake=c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"byd-arrival:command");
            wake.acquire(180000);
            boolean commandsStarted=false;
            try {
                String vin=prefs(c).getString("vin","");
                if(vin.isEmpty()) throw new IllegalStateException("Select a vehicle");
                if(actions.isEmpty()) throw new IllegalStateException("Select at least one action");
                status(c,"Authenticating and verifying control PIN…");
                BydApi client=api(c); client.verifyPin(vin);
                List<Actions.Custom> customs=customs(c);
                List<String> notes=new ArrayList<>();
                commandsStarted=true;
                // automation: this is an arrival, which leaves the A/C of a car that's already on alone.
                Routine.run(Actions.expand(actions,customs),step-> {
                    if(automation && (step.equals("START") || step.equals("OPENAIR")) && alreadyOn(c,client,vin,notes)) return;
                    runStep(c,client,vin,step,notes);
                });
                prefs(c).edit().putString("lastResult","ok").apply();
                refreshBattery(c,()->{}); // the car is awake now, so its battery level is current
                status(c,"Done: "+Actions.labels(actions,customs)+(notes.isEmpty()?"":" ("+String.join(", ",notes)+")")+". Confirmed by BYD.");
                record(c,trigger,actions,History.OK,"Confirmed by BYD."+(notes.isEmpty()?"":" "+String.join(", ",notes)+"."));
            } catch(Exception error) {
                clearSession();
                if(retryUnsent && Routine.retryable(error,commandsStarted)) {
                    // Seen 20:16: Walk away timed out while checking the PIN, and the car was left on.
                    status(c,"Network problem before anything reached the car ("+error.getClass().getSimpleName()+"); trying once more in 20 seconds.");
                    MAIN.postDelayed(()->execute(c,actions,trigger,automation,false,finished),20000);
                    return;
                }
                prefs(c).edit().putString("lastResult","fail").apply();
                if(automation) stopMonitoring(c);
                status(c,safeError(error)+(automation?" Automation stopped.":""));
                record(c,trigger,actions,History.FAIL,safeError(error)+(automation?" Automation stopped.":""));
            } finally {
                if(wake.isHeld()) wake.release();
                BUSY.set(false); prefs(c).edit().putBoolean("busy",false).apply(); finished.run();
            }
        });
    }
    /**
     * Runs after the walk-away action. Confirmed, that stay is over, so coming back is a new arrival and doesn't wait
     * out the minimum minutes between automatic starts (seen 1 Dec: back at the locked car after 4½ minutes, the start
     * waited for the fifth, with you already inside). A failed or unsent action leaves the wait in place.
     */
    static void walkAwayRan(Context c) {
        if(prefs(c).getString("lastResult","").equals("ok")) prefs(c).edit().remove("lastAutoStartAt").apply();
    }
    /** Adds an entry at the top of Recent actions. Synchronized: actions and the monitor record from different threads. */
    static synchronized void record(Context c,String trigger,List<String> actions,String outcome,String result) {
        List<History.Entry> entries=History.add(history(c),
            new History.Entry(System.currentTimeMillis(),trigger,Actions.labels(actions,customs(c)),outcome,result));
        prefs(c).edit().putString("history",History.toJson(entries)).apply();
        log(c,"recent action: "+trigger+" · "+Actions.labels(actions,customs(c))+" · "+outcome+" · "+result);
    }
    static List<History.Entry> history(Context c) { return History.parse(prefs(c).getString("history","[]")); }
    /**
     * Read before an arrival starts the A/C, so it doesn't replace the settings of a car you already switched on. Only a
     * current report saying "on" skips the start; without one the A/C starts as usual, and the log says why.
     */
    private static boolean alreadyOn(Context c,BydApi client,String vin,List<String> notes) {
        status(c,"Checking whether the car is already on…");
        try {
            org.json.JSONObject live=client.currentRealtime(vin);
            if(live==null) { log(c,"before A/C: no live data from the last minute, starting as usual"); return false; }
            log(c,"before A/C: powerGear "+live.optInt("powerGear",-1)+", reported "+(System.currentTimeMillis()/1000-live.optLong("time"))+" s ago");
            if(!BydApi.switchedOn(live)) return false;
            notes.add("car already on: A/C and seats left as they are");
            return true;
        } catch(Exception error) {
            log(c,"before A/C: couldn't read whether the car is on, starting as usual: "+safeError(error));
            return false;
        }
    }
    private static void runStep(Context c,BydApi client,String vin,String step,List<String> notes) throws Exception {
        switch(step) {
            case "START": smartStart(c,client,vin,notes); return;
            case "SECURE": closeAndLock(c,client,vin,notes); return;
            case "OPENAIR": {
                int temperature=acOnTemperature(c);
                JSONObject climate=client.climate(vin);
                status(c,"Starting A/C at "+temperature+" °C…");
                client.command(vin,"OPENAIR",BydApi.climateParams(temperature,climate.getInt("vdeTempRangeMin"),0,engineMinutes(c)));
                return;
            }
            case "SEAT_DRIVER": case "SEAT_PASSENGER": {
                JSONObject climate=client.climate(vin);
                boolean driver=step.equals("SEAT_DRIVER");
                seatHeat(c,client,vin,climate,driver?ClimatePlan.HIGH:ClimatePlan.OFF,driver?ClimatePlan.OFF:ClimatePlan.HIGH);
                return;
            }
            default:
                status(c,Actions.progress(step));
                client.command(vin,step,null);
        }
    }
    /**
     * Reads the cabin temperature, picks a level, starts the A/C, then the level's seat heat. Without a cabin reading
     * (the car has none while asleep, and then reports a made-up 0 °C outside) it uses the outside temperature at the
     * car from the weather service, and the Mild level if that fails too.
     */
    private static void smartStart(Context c,BydApi client,String vin,List<String> notes) throws Exception {
        status(c,"Reading the car's temperature…");
        JSONObject climate=client.climate(vin);
        int cabin=climate.optInt("tempInCar",NO_READING);
        // Both as BYD sends them, to compare with what the car's screen shows when a chosen range looks wrong.
        int carOutside=climate.optInt("tempOutCar",NO_READING);
        log(c,"before start: tempInCar "+cabin+", tempOutCar "+carOutside);
        ClimatePlan plan=climatePlan(c);
        String source; ClimatePlan.Level level;
        // The cabin reading can be stale and warmer than the real cabin (2 Dec: cabin 22 °C, outside 15 °C, the user saw 16 °C),
        // which chose Mild and cooled a cold car. So the colder of cabin and the car's outside reading decides; 0 is the
        // made-up outside value the sleeping car reports.
        if(cabin!=NO_READING && carOutside!=NO_READING && carOutside!=0 && carOutside<cabin) {
            source="cabin "+cabin+" °C, outside "+carOutside+" °C (car)"; level=plan.choose(carOutside);
        }
        else if(cabin!=NO_READING) { source="cabin "+cabin+" °C"; level=plan.choose(cabin); }
        else {
            Double outside=weatherAtCar(c,client,vin);
            if(outside!=null) { source="no cabin reading, outside "+Math.round(outside)+" °C (weather)"; level=plan.choose(outside); }
            else { source="no temperature reading"; level=plan.level(ClimatePlan.MILD); }
        }
        status(c,"Starting: "+level.name.toLowerCase(Locale.ROOT)+", A/C "+level.temperature+" °C, fan "+level.fan+"…");
        client.command(vin,"OPENAIR",BydApi.climateParams(level.temperature,climate.getInt("vdeTempRangeMin"),level.fan,engineMinutes(c)));
        notes.add(source+" → "+level.name+": A/C "+level.temperature+" °C, fan "+level.fan);
        if(level.driverHeat!=ClimatePlan.OFF || level.passengerHeat!=ClimatePlan.OFF) {
            seatHeat(c,client,vin,climate,level.driverHeat,level.passengerHeat);
            notes.add("seat heat: driver "+ClimatePlan.HEAT[level.driverHeat].toLowerCase(Locale.ROOT)+", passenger "+ClimatePlan.HEAT[level.passengerHeat].toLowerCase(Locale.ROOT));
        }
        readBackClimate(c,client,vin,notes);
    }
    /** Adds what the car reports its A/C is doing. The start already succeeded, so a failed read is only noted. */
    private static void readBackClimate(Context c,BydApi client,String vin,List<String> notes) {
        status(c,"Checking what the car is running…");
        try {
            org.json.JSONObject now=client.runningClimate(vin);
            if(now==null) { notes.add("the car didn't report its fan speed"); return; }
            log(c,"A/C read back: windPosition "+now.optInt("windPosition",-1)+", mainSettingTempNew "+now.optDouble("mainSettingTempNew",-1)
                +", airConditioningMode "+now.optInt("airConditioningMode",-1)+", status "+now.optInt("status",-1));
            notes.add("car reports fan "+now.getInt("windPosition")+" at "+Math.round(now.getDouble("mainSettingTempNew"))+" °C");
        } catch(Exception error) {
            log(c,"A/C read back failed: "+safeError(error));
            notes.add("couldn't read back the fan speed");
        }
    }
    /**
     * Outside temperature at the car's last known position (read once from BYD if monitoring never saved one), or null
     * when the position or the weather service fails; that is logged and Start car goes on with the Mild level.
     */
    private static Double weatherAtCar(Context c,BydApi client,String vin) {
        try {
            double[] car=savedCar(c);
            if(car==null) car=BydApi.position(client.gpsInfo(vin));
            return Weather.outside(car[0],car[1]);
        } catch(Exception error) {
            log(c,"weather lookup failed: "+safeError(error));
            return null;
        }
    }
    /**
     * Sends every Close & lock step even if one fails, so a rejected A/C off can't leave the car unlocked. The tailgate
     * is closed unless the car reports it closed already: BYD refuses closing a closed one (code 6088, seen on every
     * walk-away, 20 Nov), which made the whole action show as failed.
     */
    private static void closeAndLock(Context c,BydApi client,String vin,List<String> notes) throws Exception {
        List<String> steps=new ArrayList<>(Actions.CLOSE_AND_LOCK);
        if(tailgateClosed(c,client,vin)) { steps.remove("CLOSETRUNK"); notes.add("tailgate already closed"); }
        Map<String,Exception> failed=Routine.runAll(steps,step-> { status(c,Actions.progress(step)); client.command(vin,step,null); });
        if(failed.isEmpty()) return;
        List<String> lines=new ArrayList<>();
        failed.forEach((step,error)->lines.add(Actions.BUILT_IN.get(step)+": "+safeError(error)));
        boolean others=failed.size()<steps.size();
        throw new IOException("Command failed in Close & lock. "+String.join(" ",lines)+(others?" The other steps were confirmed.":""));
    }
    /** From the car's live data (read-only). If it can't be read, the tailgate is closed anyway, as before. */
    private static boolean tailgateClosed(Context c,BydApi client,String vin) {
        status(c,"Checking the tailgate…");
        try { return BydApi.tailgateClosed(client.realtime(vin)); }
        catch(Exception error) {
            log(c,"tailgate check failed, closing it anyway: "+safeError(error));
            return false;
        }
    }
    /**
     * Reads the car's battery level (read-only) for the widget, then runs done. A failure keeps the last level and is
     * logged: the widget then shows the older level, which the next refresh replaces.
     */
    static void refreshBattery(Context context,Runnable done) {
        Context c=context.getApplicationContext();
        if(!ready(c)) { done.run(); return; }
        IO.execute(()-> {
            try {
                int percent=BydApi.batteryPercent(api(c).realtime(prefs(c).getString("vin","")));
                log(c,"battery: "+(percent<0?"not reported":percent+"%"));
                if(percent>=0) prefs(c).edit().putInt("batteryPercent",percent).putLong("batteryAt",System.currentTimeMillis()).apply();
            } catch(Exception error) {
                clearSession();
                log(c,"battery check failed: "+safeError(error));
            }
            ArrivalWidget.updateAll(c);
            done.run();
        });
    }
    /** The car reports -129 °C when it has no reading. */
    private static final int NO_READING=-129;
    /**
     * Turns on heat (ClimatePlan.LOW or HIGH) for the seats not OFF, one command per seat, keeping the other seat as the
     * car reported it. OFF leaves that seat as it is.
     */
    private static void seatHeat(Context c,BydApi client,String vin,JSONObject climate,int driver,int passenger) throws Exception {
        int main=BydApi.seatCommandLevel(climate.optInt("mainSeatHeatState",0));
        int copilot=BydApi.seatCommandLevel(climate.optInt("copilotSeatHeatState",0));
        if(driver!=ClimatePlan.OFF) {
            main=BydApi.seatHeatCommand(driver);
            status(c,"Heating driver seat ("+ClimatePlan.HEAT[driver].toLowerCase(Locale.ROOT)+")…");
            client.command(vin,"VENTILATIONHEATING",BydApi.seatParams("1",main,copilot));
        }
        if(passenger!=ClimatePlan.OFF) {
            copilot=BydApi.seatHeatCommand(passenger);
            status(c,"Heating passenger seat ("+ClimatePlan.HEAT[passenger].toLowerCase(Locale.ROOT)+")…");
            client.command(vin,"VENTILATIONHEATING",BydApi.seatParams("2",main,copilot));
        }
    }
}
