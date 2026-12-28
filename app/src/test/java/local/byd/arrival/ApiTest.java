package local.byd.arrival;

import org.json.*;
import java.nio.file.*;
import java.util.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** In-memory HTTPS fixture. Uses synthetic credentials; never contacts BYD. */
public final class ApiTest {
    static Bangcle cipher;
    static int triggers,polls,checks,logins,sessionEnds,busy,statusReads,idleReads,liveReads,staleReads;
    static boolean reject;
    static final String USER="fixture@example.invalid", PASS="synthetic-password", PIN="123456";
    static void check(boolean ok,String text) { checks++;if(!ok)throw new AssertionError(text); }
    public static void main(String[] args) throws Exception {
        byte[] tables=Files.readAllBytes(Path.of(args[0]));cipher=new Bangcle(tables);
        URL.setURLStreamHandlerFactory(protocol->protocol.equals("https")?new URLStreamHandler() {
            protected URLConnection openConnection(URL url) { return new Fixture(url); }
        }:null);
        BydApi api=new BydApi(tables,USER,PASS,PIN,Regions.host("au"),"AU","Australia/Sydney");
        JSONArray cars=api.vehicles();check(cars.length()==1,"vehicle discovery");
        api.verifyPin("SYNTHETICVIN");
        api.command("SYNTHETICVIN","OPENAIR",BydApi.climateParams(21,17,5,30));
        check(triggers==1,"exactly one command trigger");
        check(polls==2,"pending res=1 is not success");
        reject=true;
        try { api.command("SYNTHETICVIN","OPENDOOR",null);throw new AssertionError("must reject PIN error"); }
        catch(IOException expected) { check(expected.getMessage().contains("5011"),"numeric error only"); }
        check(triggers==2,"rejected command not retried");
        String[] endedCode={""}; api.onSessionEnded=code->endedCode[0]=code;
        reject=false; int before=logins; sessionEnds=1;
        api.command("SYNTHETICVIN","OPENAIR",BydApi.climateParams(21,17,5,30));
        check(logins==before+1,"a session ended by a login elsewhere signs in again by itself");
        check(endedCode[0].equals("1005"),"an ended session is reported, so the log shows when another device signed in");
        check(triggers==3,"the command BYD refused for the ended session is sent once more, once");
        BydApi.busyWaitMs=0; busy=2;
        List<String> progress=new ArrayList<>(); api.onCommandProgress=progress::add;
        api.command("SYNTHETICVIN","OPENAIR",BydApi.climateParams(21,17,5,30));
        check(triggers==6,"a car still busy with the last command (6024) is asked again until it accepts, as in pyBYD");
        check(progress.size()==3 && progress.get(0).equals("OPENAIR: car busy (6024), try 1 of 3") && progress.get(1).endsWith("try 2 of 3")
            && progress.get(2).matches("OPENAIR confirmed after \\d+ ms, 1 result checks"),"busy refusals and the time to confirm are reported: "+progress);
        busy=3;
        try { api.command("SYNTHETICVIN","OPENAIR",BydApi.climateParams(21,17,5,30));throw new AssertionError("must give up"); }
        catch(IOException expected) { check(triggers==9 && expected.getMessage().contains("6024"),"gives up after 3 tries and says the car is busy"); }
        before=logins; sessionEnds=2;
        try { api.command("SYNTHETICVIN","OPENAIR",BydApi.climateParams(21,17,5,30));throw new AssertionError("must give up"); }
        catch(IOException expected) { check(logins==before+1 && triggers==9 && expected.getMessage().startsWith("BYD "),"signs in again only once, then reports why"); }
        check(BydApi.finished(new JSONObject().put("res",2)),"immediate success needs no serial");
        check(!BydApi.finished(new JSONObject().put("controlState",0)),"controlState 0 is pending");
        try { BydApi.finished(new JSONObject().put("controlState",2));throw new AssertionError("must reject failure"); }
        catch(IOException expected) { check(true,"controlState 2 is rejection"); }
        double[] at=BydApi.position(new JSONObject().put("data",new JSONObject().put("latitude",32.1).put("longitude",34.8)));
        check(at[0]==32.1 && at[1]==34.8,"car position read from nested GPS data");
        double[] stamped=BydApi.position(new JSONObject().put("data",new JSONObject().put("latitude",32.1).put("longitude",34.8).put("gpsTimeStamp",1794156502L)));
        check(stamped[2]==1794156502,"the car position carries BYD's report time, so the log can show how old it was");
        check(at[2]==0,"a position without a report time says so with 0");
        try { BydApi.position(new JSONObject().put("data",new JSONObject().put("latitude",0).put("longitude",0)));throw new AssertionError("must reject 0,0"); }
        catch(IOException expected) { check(expected.getMessage().startsWith("BYD "),"0,0 is no position, and the reason is shown to the user"); }
        JSONObject none=new JSONObject().put("data",new JSONObject().put("latitude",0).put("longitude",0));
        JSONObject fix=new JSONObject().put("data",new JSONObject().put("latitude",32.75).put("longitude",34.97));
        int[] asked={0};
        double[] found=BydApi.firstPosition(()->++asked[0]<3?none:fix,4,0);
        check(found[0]==32.75 && asked[0]==3,"asks again while BYD has no position, and returns the first real one");
        asked[0]=0;
        try { BydApi.firstPosition(()-> { asked[0]++; return none; },4,0); throw new AssertionError("must give up"); }
        catch(IOException expected) { check(asked[0]==4,"gives up after 4 tries with no position"); }
        BydApi.statusWaitMs=0; idleReads=1; statusReads=0;
        JSONObject running=api.runningClimate("SYNTHETICVIN");
        check(statusReads==2 && running.getInt("windPosition")==7,"the status is read again until the car reports a fan speed, which may differ from the one sent");
        idleReads=99; statusReads=0;
        check(api.runningClimate("SYNTHETICVIN")==null && statusReads==3,"a car that never reports a fan speed is read 3 times, then given up on");
        staleReads=2; liveReads=0;
        JSONObject live=api.currentRealtime("SYNTHETICVIN");
        check(liveReads==3 && BydApi.switchedOn(live),"an old cached report (car off) is passed over for the current one (car on)");
        staleReads=99; liveReads=0;
        check(api.currentRealtime("SYNTHETICVIN")==null && liveReads==4,"with only old reports, after 3 more polls nothing is claimed about the car");
        System.out.println("PASS: "+checks+" API fixture checks");
    }
    static final class Fixture extends HttpURLConnection {
        final ByteArrayOutputStream request=new ByteArrayOutputStream();
        Fixture(URL url) { super(url); }
        public void connect() {} public void disconnect() {} public boolean usingProxy() {return false;}
        public OutputStream getOutputStream() {return request;}
        public int getResponseCode() {return 200;}
        public Map<String,List<String>> getHeaderFields() {return Collections.emptyMap();}
        public InputStream getInputStream() throws IOException {
            try {
                JSONObject outer=new JSONObject(cipher.decode(new JSONObject(request.toString(StandardCharsets.UTF_8)).getString("request")));
                String key=Crypto.md5("test-encryption-token");
                String endpoint=url.getPath();
                check(url.getHost().equals("dilinkappoversea-au.byd.auto"),"requests go to the chosen server");
                check(outer.getString("countryCode").equals("AU"),"requests carry the chosen country");
                Object payload;
                if(endpoint.endsWith("/login")) {
                    check(outer.getString("signKey").equals(PASS),"password in encrypted envelope only");
                    key=Crypto.md5(Crypto.md5(PASS)); logins++;
                    check(new JSONObject(Crypto.decrypt(outer.getString("encryData"),key)).getString("timeZone").equals("Australia/Sydney"),"login carries the phone's time zone");
                    check(!outer.has("appName"),"BYD answers 1033 to a login that names pyBYD as its app (seen 22 Dec)");
                    Map<String,String> signed=new LinkedHashMap<>();
                    JSONObject login=new JSONObject(Crypto.decrypt(outer.getString("encryData"),key));
                    for(String name:login.keySet()) signed.put(name,login.getString(name));
                    for(String name:List.of("countryCode","functionType","identifier","identifierType","language","reqTimestamp")) signed.put(name,outer.getString(name));
                    check(outer.getString("sign").equals(Crypto.sign(signed,Crypto.md5(PASS))),"the login signature covers exactly the fields sent");
                    payload=new JSONObject().put("token",new JSONObject().put("userId","fixture-user").put("encryToken","test-encryption-token").put("signToken","test-sign-token"));
                } else {
                    // The same account signing in elsewhere ends this session: BYD answers 1005 and does nothing.
                    if(sessionEnds>0) { sessionEnds--; return response(new JSONObject().put("code","1005")); }
                    JSONObject inner=new JSONObject(Crypto.decrypt(outer.getString("encryData"),key));
                    if(endpoint.endsWith("getAllListByUserId")) payload=new JSONArray().put(new JSONObject().put("vin","SYNTHETICVIN"));
                    else if(endpoint.contains("vehicleRealTime")) {
                        check(endpoint.endsWith(liveReads==0?"vehicleRealTimeRequest":"vehicleRealTimeResult"),"asked once, then polled");
                        check(liveReads==0 || inner.getString("requestSerial").equals("fixture-live"),"live data polls stay correlated");
                        liveReads++;
                        boolean stale=staleReads-->0;
                        payload=new JSONObject().put("requestSerial","fixture-live").put("powerGear",stale?1:3)
                            .put("time",System.currentTimeMillis()/1000-(stale?1800:2));
                    }
                    else if(endpoint.endsWith("getStatusNow")) {
                        // Field names as the owner's Atto 3 reported them (29 Nov); windPosition is 0 while the A/C is off.
                        statusReads++;
                        boolean idle=idleReads-->0;
                        payload=new JSONObject().put("statusNow",new JSONObject().put("windPosition",idle?0:7)
                            .put("mainSettingTempNew",17.0).put("airConditioningMode",1).put("status",idle?2:1));
                    }
                    else {
                        check(inner.getString("commandPwd").equals(Crypto.md5(PIN)),"PIN hashed, not plaintext");
                        // Real BYD acknowledges a correct PIN with no respondData at all.
                        if(endpoint.endsWith("verifyControlPassword")) return response(new JSONObject().put("code","0"));
                        else if(endpoint.endsWith("remoteControl")) {
                            triggers++;
                            if(reject) return response(new JSONObject().put("code","5011"));
                            if(busy>0) { busy--; return response(new JSONObject().put("code","6024")); }
                            check(inner.getString("commandType").equals("OPENAIR"),"climate command identifier");
                            JSONObject params=new JSONObject(inner.getString("controlParamsMap"));
                            check(params.getInt("remoteMode")==4,"immediate mode required");
                            check(params.getInt("cycleMode")==2,"recirculation set");
                            check(!params.has("windMode") && params.getInt("windLevel")==5,"fan speed sent, no invented parameters");
                            check(params.getInt("airConditioningMode")==2,"manual mode goes with a chosen fan speed");
                            check(params.getInt("mainSettingTemp")==5,"temperature converted using the car range");
                            check(params.getInt("timeSpan")==5,"30 minute duration");
                            payload=new JSONObject().put("requestSerial","fixture-request");
                        } else {
                            check(inner.getString("requestSerial").equals("fixture-request"),"poll correlated to trigger");
                            payload=new JSONObject().put("res",++polls==1?1:2);
                        }
                    }
                }
                return response(new JSONObject().put("code","0").put("respondData",Crypto.encrypt(payload.toString(),key)));
            } catch(Exception e) {throw new IOException("Fixture failure",e);}
        }
        InputStream response(JSONObject data) {
            String body=new JSONObject().put("response",cipher.encode(data.toString())).toString();
            return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
        }
    }
}
