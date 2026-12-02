package local.byd.arrival;

import android.app.NotificationManager;
import android.content.*;
import android.content.res.AssetManager;
import android.os.PowerManager;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Offline replay of an arrival through the app's real AppRuntime.execute, with Android stubbed and BYD answered in
 * memory. Synthetic account; nothing leaves the machine. Prints each run's requests in the order the app made them.
 */
public final class ArrivalFlowTest {
    static final String USER="fixture@example.invalid", PASS="synthetic-password";
    static Bangcle cipher;
    static int checks;
    /** What BYD holds for the car in the current run. */
    static final List<String> trace=new ArrayList<>();
    static int firstGear, laterGear, firstAgeSeconds, liveReads;
    static long unlockSentAt, firstReportAt;
    static boolean refuseLock;
    /** What the fixture car reports as cabin and outside temperature; the controlParamsMap of each command sent. */
    static int cabinTemp=27, outsideTemp=25;
    static final List<String> params=new ArrayList<>();

    static void check(boolean ok,String text) { checks++; if(!ok) throw new AssertionError(text+"\n"+String.join("\n",trace)); }

    public static void main(String[] args) {
        // AppRuntime's worker thread keeps the JVM alive, so exit explicitly: a failed check must not hang the build.
        try { runAll(args); System.exit(0); }
        catch(Throwable failure) { failure.printStackTrace(); System.exit(1); }
    }
    private static void runAll(String[] args) throws Exception {
        File tables=new File(args[0]);
        cipher=new Bangcle(Files.readAllBytes(tables.toPath()));
        URL.setURLStreamHandlerFactory(protocol->protocol.equals("https")?new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { return new Fixture(url); }
        }:null);
        BydApi.statusWaitMs=0;

        Run off=arrive(tables,"current report: car off",1,1,0);
        check(firstReportAt>=unlockSentAt,"the current report is from after the unlock");
        check(off.sent("A/C start")==1 && off.sent("seat heat")==2,"an off report still allows Start and its seat heat");

        Run on=arrive(tables,"current report: car on",3,3,0);
        check(firstReportAt>=unlockSentAt,"the current report is from after the unlock");
        check(on.sent("A/C start")==0 && on.sent("seat heat")==0,"a current on report sends no A/C and no seat command");
        check(on.result.contains("car already on"),"the result says why");

        // KNOWN LIMITATION in v68, recorded as it behaves today: any report under a minute old is believed, even one
        // from before the unlock, and no newer one is asked for. A fix must change these expectations.
        Run missedOn=arrive(tables,"cached 30 s old, from before the unlock: says off, car has since been switched on",1,3,30);
        check(firstReportAt<unlockSentAt && liveReads==1,"the cached report predates the unlock and is the only one read");
        check(missedOn.sent("A/C start")==1 && missedOn.sent("seat heat")==2,"v68 overrides the A/C of the car that is on");

        Run missedOff=arrive(tables,"cached 30 s old, from before the unlock: says on, car has since been switched off",3,1,30);
        check(firstReportAt<unlockSentAt && liveReads==1,"the cached report predates the unlock and is the only one read");
        check(missedOff.sent("A/C start")==0 && missedOff.sent("seat heat")==0,"v68 skips Start although the car is off");

        // 22 °C in the cabin but 15 °C outside (2 Dec report): heat, not cool. Fixture only, nothing reaches a real car.
        cabinTemp=22; outsideTemp=15;
        Run cold=arrive(tables,"cabin 22 °C, outside 15 °C",1,1,0);
        // Freezing: A/C 24 °C is scale 8 on a 17 °C range (24-16), manual fan 3; driver seat high (chair 1, heat 1).
        String ac=params.stream().filter(line->line.startsWith("OPENAIR ")).findFirst().orElse("");
        String seat=params.stream().filter(line->line.startsWith("VENTILATIONHEATING ")).findFirst().orElse("");
        check(cold.result.contains("outside 15 °C (car) → Freezing: A/C 24 °C"),"the colder outside reading picks Freezing: "+cold.result);
        check(cold.sent("A/C start")==1 && ac.contains("\"mainSettingTemp\":8"),"the A/C request is for 24 °C (scale 8): "+ac);
        check(cold.sent("seat heat")==1 && seat.contains("\"chairType\":\"1\"") && seat.contains("\"mainHeat\":1"),"the driver seat is set to high: "+seat);
        System.out.println("   A/C request: "+ac+"\n   Seat request: "+seat);
        cabinTemp=27; outsideTemp=25;

        check(!waitsAfterWalkAway(tables,false),"a confirmed walk-away action ends the wait between automatic starts");
        check(waitsAfterWalkAway(tables,true),"a refused walk-away action leaves the wait in place");

        System.out.println("PASS: "+checks+" arrival flow checks");
    }

    /** Runs a walk-away Lock as MonitorService.leave does; true if the last automatic start is still remembered. */
    static boolean waitsAfterWalkAway(File tables,boolean refused) throws Exception {
        trace.clear(); refuseLock=refused;
        AppRuntime.clearSession();
        Phone phone=new Phone(tables);
        phone.getSharedPreferences("settings",0).edit().putString("vin","SYNTHETICVIN").putLong("lastAutoStartAt",1L).commit();
        CountDownLatch done=new CountDownLatch(1);
        AppRuntime.execute(phone,List.of("LOCKDOOR"),"Fixture walk away",false,true,()->{ AppRuntime.walkAwayRan(phone); done.countDown(); });
        check(done.await(60,TimeUnit.SECONDS),"the walk-away action finishes");
        check(AppRuntime.history(phone).get(0).outcome.equals(refused?History.FAIL:History.OK),"the walk-away Lock ends as the fixture answers");
        return AppRuntime.prefs(phone).contains("lastAutoStartAt");
    }

    static final class Run {
        final String result;
        Run(String result) { this.result=result; }
        long sent(String command) { return trace.stream().filter(line->line.equals(command+" sent")).count(); }
    }

    /** The BYD report is first (gear, age), and any later poll would show laterGear, reported now. */
    static Run arrive(File tables,String name,int gear,int later,int ageSeconds) throws Exception {
        trace.clear(); params.clear(); liveReads=0; firstGear=gear; laterGear=later; firstAgeSeconds=ageSeconds;
        AppRuntime.clearSession();
        Phone phone=new Phone(tables);
        ClimatePlan plan=ClimatePlan.defaults();
        ClimatePlan.Level warm=plan.level(3).withHeat(ClimatePlan.HIGH,ClimatePlan.LOW);
        phone.getSharedPreferences("settings",0).edit().putString("vin","SYNTHETICVIN")
            .putString("climatePlan",plan.withLevel(3,warm).toJson()).apply();
        CountDownLatch done=new CountDownLatch(1);
        // The call MonitorService.arrival makes.
        AppRuntime.execute(phone,Actions.arrival(AppRuntime.arrivalAction(phone),AppRuntime.customs(phone)),"Fixture arrival",true,true,done::countDown);
        check(done.await(60,TimeUnit.SECONDS),"the arrival finishes");
        History.Entry entry=AppRuntime.history(phone).get(0);
        System.out.println("\n== "+name);
        for(String line:trace) System.out.println("   "+line);
        for(String line:Files.readAllLines(new File(phone.dir,"readings.log").toPath()))
            if(line.contains("before A/C")) System.out.println("   app log: "+line.substring(15));
        System.out.println("   Recent actions: "+entry.outcome+" · "+entry.result);
        check(entry.outcome.equals(History.OK),"the arrival succeeds: "+entry.result);
        check(cabinTemp!=27 || !trace.contains("A/C start sent") || entry.result.contains("cabin 27 °C, outside 25 °C (car) → Warm"),"the colder outside reading picks the range: "+entry.result);
        int confirmed=trace.indexOf("unlock confirmed");
        int firstRead=0;
        while(firstRead<trace.size() && !trace.get(firstRead).startsWith("live data")) firstRead++;
        check(firstRead<trace.size(),"the arrival reads the car's status");
        check(confirmed>=0 && confirmed<firstRead,"BYD confirms the unlock before the app reads the car's status");
        int start=trace.indexOf("A/C start sent");
        check(start<0 || start>firstRead,"the status is read before any A/C start");
        return new Run(entry.result);
    }

    /** Just enough of an Android phone for AppRuntime: settings in memory, the log in a temporary folder. */
    static final class Phone extends Context {
        final File dir;
        private final File tables;
        private final Map<String,Prefs> prefs=new HashMap<>();
        Phone(File tables) throws IOException {
            this.tables=tables;
            dir=Files.createTempDirectory("arrival-flow").toFile();
            dir.deleteOnExit();
            new File(dir,"readings.log").deleteOnExit();
        }
        public Context getApplicationContext() { return this; }
        public SharedPreferences getSharedPreferences(String name,int mode) { return prefs.computeIfAbsent(name,key->new Prefs()); }
        public <T> T getSystemService(Class<T> type) {
            if(type==NotificationManager.class) return type.cast(new NotificationManager());
            return type.cast(new PowerManager());
        }
        public File getExternalFilesDir(String type) { return dir; }
        public AssetManager getAssets() { return new AssetManager(tables); }
        public boolean stopService(Intent intent) { return true; }
    }

    static final class Prefs implements SharedPreferences, SharedPreferences.Editor {
        private final Map<String,Object> values=new ConcurrentHashMap<>();
        public String getString(String key,String fallback) { return (String)values.getOrDefault(key,fallback); }
        public int getInt(String key,int fallback) { return (Integer)values.getOrDefault(key,fallback); }
        public long getLong(String key,long fallback) { return (Long)values.getOrDefault(key,fallback); }
        public boolean getBoolean(String key,boolean fallback) { return (Boolean)values.getOrDefault(key,fallback); }
        @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key,Set<String> fallback) { return (Set<String>)values.getOrDefault(key,fallback); }
        public boolean contains(String key) { return values.containsKey(key); }
        public Editor edit() { return this; }
        public Editor putString(String key,String value) { values.put(key,value); return this; }
        public Editor putInt(String key,int value) { values.put(key,value); return this; }
        public Editor putLong(String key,long value) { values.put(key,value); return this; }
        public Editor putBoolean(String key,boolean value) { values.put(key,value); return this; }
        public Editor putStringSet(String key,Set<String> value) { values.put(key,value); return this; }
        public Editor remove(String key) { values.remove(key); return this; }
        public void apply() {}
        public boolean commit() { return true; }
    }

    /** BYD in memory. The unlock is accepted as pending and confirmed on the first result check. */
    static final class Fixture extends HttpURLConnection {
        private final ByteArrayOutputStream request=new ByteArrayOutputStream();
        Fixture(URL url) { super(url); }
        public void connect() {} public void disconnect() {} public boolean usingProxy() { return false; }
        public OutputStream getOutputStream() { return request; }
        public int getResponseCode() { return 200; }
        public Map<String,List<String>> getHeaderFields() { return Collections.emptyMap(); }
        public InputStream getInputStream() throws IOException {
            try {
                JSONObject outer=new JSONObject(cipher.decode(new JSONObject(request.toString(StandardCharsets.UTF_8)).getString("request")));
                String endpoint=url.getPath(), key=Crypto.md5("test-encryption-token");
                if(endpoint.endsWith("/login")) {
                    key=Crypto.md5(Crypto.md5(PASS));
                    return reply(key,new JSONObject().put("token",new JSONObject().put("userId","fixture-user")
                        .put("encryToken","test-encryption-token").put("signToken","test-sign-token")));
                }
                JSONObject inner=new JSONObject(Crypto.decrypt(outer.getString("encryData"),key));
                if(endpoint.endsWith("verifyControlPassword")) return wrap(new JSONObject().put("code","0"));
                if(endpoint.endsWith("/remoteControl")) return reply(key,command(inner.getString("commandType"),inner.optString("controlParamsMap")));
                if(endpoint.endsWith("/remoteControlResult")) {
                    trace.add("unlock confirmed");
                    return reply(key,new JSONObject().put("res",2));
                }
                if(endpoint.contains("vehicleRealTime")) return reply(key,liveData());
                if(endpoint.endsWith("getStatusNow")) {
                    trace.add("climate read");
                    return reply(key,new JSONObject().put("statusNow",new JSONObject().put("tempInCar",cabinTemp).put("tempOutCar",outsideTemp).put("vdeTempRangeMin",17)
                        .put("mainSeatHeatState",1).put("copilotSeatHeatState",1).put("windPosition",5)
                        .put("mainSettingTempNew",17.0).put("airConditioningMode",2).put("status",1)));
                }
                throw new AssertionError("unexpected request "+endpoint);
            } catch(Exception error) { throw new IOException("Fixture failure",error); }
        }
        private static JSONObject command(String type,String controlParams) {
            params.add(type+" "+controlParams);
            if(type.equals("OPENDOOR")) {
                unlockSentAt=System.currentTimeMillis()/1000;
                trace.add("unlock sent");
                trace.add("unlock pending");
                return new JSONObject().put("res",1).put("requestSerial","fixture-unlock");
            }
            if(type.equals("LOCKDOOR")) return new JSONObject().put("res",refuseLock?3:2);
            if(type.equals("OPENAIR")) trace.add("A/C start sent");
            else if(type.equals("VENTILATIONHEATING")) trace.add("seat heat sent");
            else throw new AssertionError("unexpected command "+type);
            return new JSONObject().put("res",2);
        }
        private static JSONObject liveData() {
            boolean first=liveReads++==0;
            long now=System.currentTimeMillis()/1000;
            int gear=first?firstGear:laterGear;
            // A report older than the unlock is stamped from before the unlock was sent.
            long time=first && firstAgeSeconds>0?unlockSentAt-firstAgeSeconds:now;
            if(first) firstReportAt=time;
            trace.add("live data read: powerGear "+gear+", report "+(now-time)+" s old"
                +(time<unlockSentAt?" (from before the unlock)":""));
            return new JSONObject().put("requestSerial","fixture-live").put("powerGear",gear).put("time",time);
        }
        private static InputStream reply(String key,JSONObject payload) throws Exception {
            return wrap(new JSONObject().put("code","0").put("respondData",Crypto.encrypt(payload.toString(),key)));
        }
        private static InputStream wrap(JSONObject data) {
            String body=new JSONObject().put("response",cipher.encode(data.toString())).toString();
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
    }
}
