package com.amazfit.balance2fix;
import java.util.*;
import java.lang.reflect.*;
import java.nio.*;
import java.io.*;
import java.util.zip.*;
import android.content.SharedPreferences;
import android.app.Notification.Action;
import android.app.PendingIntent;
import android.service.notification.StatusBarNotification;
import com.mc.miband1.model.UserPreferences;
import com.mc.miband1.model.UserPreferences.Weather;
import com.amazfit.balance2fix.HookBridge.MethodHook;
import com.amazfit.balance2fix.HookBridge.MethodHook.MethodHookParam;
public class Check {
    static final Class<?> N=NotifyWeatherHook.class, W=WhoscallCallerIdBridge.class;
    static final Map<String,MethodHook> hooks=new HashMap<>();
    static class WeatherSync { public boolean j(UserPreferences p){return true;} }
    static class Dispatcher { public void h2(android.content.Context ctx, String action){} }
    static class Progress { public int f=3; public void l(boolean ok){} }
    static class Service { public PendingIntent T,U; }
    static boolean failBuilder;
    static class Packet {}
    static class Display { android.text.SpannableString name; }
    enum CallType { INCOMING }
    static class BuilderBase { public Display build(Object raw,Object detail,CallType type,boolean incoming){return null;} }
    static class Intermediate extends BuilderBase {}
    static class Builder extends Intermediate {}
    static class Two { Builder leaf = new Builder(); }
    static class One { Two item = new Two(); One cycle = this; }
    static class Dialog { One item = new One(); }
    static class Endpoint {public void f(Packet p,int i,byte[] data){}}
    static Field field(String n)throws Exception{Field f=N.getDeclaredField(n);f.setAccessible(true);return f;}
    static Object call(Class<?> c,String name,Object... a)throws Exception{
        for(Method m:c.getDeclaredMethods())if(m.getName().equals(name)&&m.getParameterCount()==a.length){
            m.setAccessible(true);
            return m.invoke(Modifier.isStatic(m.getModifiers())?null:new NotifyWeatherHook(),a);
        }
        throw new NoSuchMethodException(name);
    }
    static MethodHookParam before(String name,Object owner,Object... args)throws Throwable{
        MethodHookParam p=new MethodHookParam(); p.args=args; p.thisObject=owner;hooks.get(name).beforeHookedMethod(p);return p;
    }
    static void check(String s,boolean pass,Object got){System.out.println((pass?"PASS ":"FAIL ")+s+" -> "+got);}
    public static void main(String[] args)throws Throwable{
        var cl=Check.class.getClassLoader();
        HookBridge.setBackend(new HookBridge.Backend(){
            public void hookMethod(Method m,MethodHook h){
                if(failBuilder && m.getName().equals("build")) throw new IllegalStateException("registration failed");
                hooks.put(m.getName(),h);
            }
            public String getApiDescription(){return "mock";}
            public void log(int l,String t,String m,Throwable e){}
            public SharedPreferences getModulePreferences(String name){
                return (SharedPreferences)Proxy.newProxyInstance(cl,new Class[]{SharedPreferences.class},(p,m,a)->{
                    if(m.getName().equals("getBoolean"))return name.equals(MainActivity.PREFS_NAME)?false:a[1];
                    return null;
                });
            }
        });
        var flag=W.getDeclaredField("sDisplayBuilderHooked");
        flag.setAccessible(true);
        call(W,"hookWhoscallDisplayBuilderDirect",cl);
        check("Whoscall 8.53 direct builder",hooks.containsKey("a") && !hooks.containsKey("onClick"),hooks.keySet());
        hooks.remove("a");
        ((java.util.concurrent.atomic.AtomicBoolean)flag.get(null)).set(false);
        call(W,"discoverAndHookDisplayBuilderFromService",new Dialog(),CallType.class);
        check("service -> controller -> container -> inherited builder",hooks.containsKey("build"),hooks.containsKey("build"));
        ((java.util.concurrent.atomic.AtomicBoolean)flag.get(null)).set(false);
        hooks.remove("build");
        call(W,"discoverAndHookDisplayBuilderFromService",new One(),CallType.class);
        check("service -> container -> inherited builder",hooks.containsKey("build"),hooks.containsKey("build"));
        ((java.util.concurrent.atomic.AtomicBoolean)flag.get(null)).set(false);
        hooks.remove("build");
        failBuilder=true;
        try {call(W,"tryHookDisplayBuilderClass",Builder.class,CallType.class);}
        catch(InvocationTargetException expected){if(!(expected.getCause() instanceof IllegalStateException)) throw expected;}
        failBuilder=false;
        call(W,"discoverAndHookDisplayBuilderFromService",new One(),CallType.class);
        check("failed registration can retry",hooks.containsKey("build"),hooks.containsKey("build"));
        boolean voip=(boolean)call(VoipTelecomGuard.class,"isGuardEnabled");
        boolean who=WhoscallCallerIdBridge.isEnabled();
        check("VoIP guard off",!voip,voip);check("Whoscall off",!who,who);
        check("caller ID sender identity",BridgeIpc.trustedSender(WhoscallCallerIdBridge.WHOSCALL_PACKAGE,true)
                && BridgeIpc.trustedSender(BridgeIpc.MODULE,true) && !BridgeIpc.trustedSender(null,true)
                && !BridgeIpc.trustedSender("untrusted",true),"Whoscall and module only");
        check("Notify status sender identity",BridgeIpc.trustedSender(NotifyWeatherHook.TARGET_PACKAGE,false)
                && !BridgeIpc.trustedSender(WhoscallCallerIdBridge.WHOSCALL_PACKAGE,false)
                && !BridgeIpc.trustedSender(null,false),"Notify only");
        var gate=new TransferGate();
        long first=gate.beginAgps();
        check("reserve during download",first!=0 && gate.beginAgps()==0 && gate.beginSend()==0 && !gate.beginInstall(),first);
        check("one send per reservation",gate.ready(first,new File("test")) && gate.beginSend()==first
                && gate.beginSend()==0 && !gate.beginInstall(),gate.current());
        check("ZPK excludes AGPS",gate.finishAgps(first) && gate.beginInstall() && !gate.beginInstall()
                && gate.beginAgps()==0 && gate.beginSend()==0,gate.current());
        gate.finishInstall();
        long second=gate.beginSend();
        check("stale timeout cannot release next session",second>first && !gate.finishAgps(first)
                && gate.current()==second && gate.finishAgps(second),second);
        boolean same=(boolean)call(W,"phoneNumbersMatch","0912123456","0988123456","");
        check("different numbers with same last 6",!same,same);
        check("Taiwan domestic and international formats",(boolean)call(W,"phoneNumbersMatch","0912123456","+886912123456",""),"normalized");
        call(W,"putCallerEntry",new WhoscallCallerIdBridge.CallerIdEntry("0212345678","","city A","",false,System.currentTimeMillis()));
        Object hit=call(W,"lookupCachedCaller","0412345678",System.currentTimeMillis());
        check("different area codes with same last 8",hit==null,hit==null?"miss":"wrong hit");
        var t=new NotifyAutoResolver.ResolvedTargets();
        for(Field f:t.getClass().getFields()) if(f.getType()==String.class&&!Modifier.isStatic(f.getModifiers()))f.set(t,f.getName());
        var cache=NotifyAutoResolver.ResolvedTargets.fromProperties(t.toProperties(),t.apkFingerprint);
        var diffs=new ArrayList<String>();
        for(Field f:t.getClass().getFields()) if(f.getType()==String.class&&!Modifier.isStatic(f.getModifiers())&&!Objects.equals(f.get(cache),f.get(t)))diffs.add(f.getName());
        check("AutoResolver string properties round trip",diffs.isEmpty(),diffs);
        t=new NotifyAutoResolver.ResolvedTargets();
        t.weatherSyncClass=WeatherSync.class.getName();t.agpsProgressKu8Class=Progress.class.getName();t.agpsEndpointS6Class=Endpoint.class.getName();t.bleDevicePacketClass=Packet.class.getName();
        field("sAutoTargets").set(null,t);
        call(N,"hookGenericWeatherReceiver",cl);call(N,"hookAgpsFixPipeline",cl);
        t.localBroadcastClass=Dispatcher.class.getName();
        call(N,"hookBroadcastFailureOverride",cl);
        var failure="com.mc.miband.weatherUpdateFailed";
        Object action=before("h2",new Dispatcher(),null,failure).args[1];
        check("weather failure before any successful sync stays a failure",failure.equals(action),action);
        field("sEnableWeatherFix").set(null,false);
        action=before("h2",new Dispatcher(),null,failure).args[1];
        check("weather off leaves failure broadcast alone",failure.equals(action),action);
        var sync=before("j",new WeatherSync(),new UserPreferences());
        check("weather off leaves original sync decision",!sync.isReturnEarly(),"returnEarly="+sync.isReturnEarly()+", result="+sync.getResult());
        Weather a=new Weather();a.i="Taipei";a.I.add("Taipei hourly");for(int i=0;i<10;i++)a.z.add(null);
        before("wv",null,a);check("weather off preserves 10 days",a.z.size()==10,a.z.size());
        field("sEnableWeatherFix").set(null,true);
        a.q=25.03;a.x=121.56;
        before("wv",null,a);
        Weather sameCity=new Weather();sameCity.i=a.i;sameCity.q=a.q;sameCity.x=a.x;
        before("wv",null,sameCity);
        check("restore same-city hourly forecast",sameCity.I.equals(a.I) && sameCity.I!=a.I && !sameCity.I.isEmpty(),sameCity.I);
        Weather b=new Weather();b.i="Kaohsiung";before("wv",null,b);
        check("no hourly forecasts carried across cities",b.I.isEmpty(),b.I);
        check("city change clears stale coordinates",call(N,"getRealCoordinates",cl,null)==null,"no coordinates");
        check("reject out-of-range or missing coordinates",!(boolean)call(N,"validCoordinates",91d,121d)
                && !(boolean)call(N,"validCoordinates",1d,Double.NaN)
                && (boolean)call(N,"validCoordinates",0d,100d),"equator allowed");
        field("sAppContext").set(null,new android.content.Context());
        UserPreferences.afterGet=w->{try{var p=new MethodHookParam();p.setOriginalResult(w);hooks.get("L7").afterHookedMethod(p);}catch(Throwable e){throw new RuntimeException(e);}};
        new UserPreferences().L7();
        check("blank city getter depth stays bounded (test stops at 8)",UserPreferences.maxDepth<=2,UserPreferences.maxDepth);
        field("sAppContext").set(null,null);
        var sbn=new StatusBarNotification();var reject=new Action("拒絕通話");var answer=new Action("接聽通話");sbn.n.actions=new Action[]{reject,answer};
        var svc=new Service();call(N,"extractAndFixVoipPendingIntents",svc,sbn,cl);
        check("answer and decline actions assigned correctly",svc.U==answer.actionIntent&&svc.T==reject.actionIntent,"answer points to reject="+(svc.U==reject.actionIntent));
        sbn.n.actions=new Action[]{answer,reject};svc=new Service();
        call(N,"extractAndFixVoipPendingIntents",svc,sbn,cl);
        check("answer first in notification",svc.U==answer.actionIntent&&svc.T==reject.actionIntent,"reversed");
        sbn.n.actions=new Action[]{new Action("回覆"),new Action("已讀")};
        call(N,"extractAndFixVoipPendingIntents",svc,sbn,cl);
        check("ambiguous actions preserve existing intents",svc.U==answer.actionIntent&&svc.T==reject.actionIntent,"unchanged");
        sbn.n.actions=new Action[]{new Action("結束通話")};svc=new Service();
        call(N,"extractAndFixVoipPendingIntents",svc,sbn,cl);
        check("end call cannot reuse previous answer",svc.U==null && call(N,"getOrExtractVoipIntent",cl,true)==null,svc.U);
        var items=new LinkedHashMap<Byte,byte[]>();items.put((byte)0x95,new byte[72]);items.put((byte)0x96,new byte[72]);
        var raw=(byte[])call(N,"buildUihhContainerBytes",cl,items);
        check("valid UIHH cache",(boolean)call(N,"uihhMatchesDesiredMode",raw,5),raw.length);
        raw[50]=1;
        check("ignore damaged UIHH cache",!(boolean)call(N,"uihhMatchesDesiredMode",raw,5),"changed payload byte");
        byte[] badItem=raw.clone();
        var crc=new CRC32();crc.update(badItem,32,badItem.length-32);
        ByteBuffer.wrap(badItem).order(ByteOrder.LITTLE_ENDIAN).putInt(12,(int)crc.getValue());
        check("reject invalid item despite correct outer CRC",!(boolean)call(N,"uihhMatchesDesiredMode",badItem,5),"item CRC");
        raw[50]=0;
        check("ignore truncated UIHH cache",!(boolean)call(N,"uihhMatchesDesiredMode",Arrays.copyOf(raw,raw.length-1),5),"missing last byte");
        int hours=(int)((System.currentTimeMillis()-315964800000L)/3600000L);
        ByteBuffer.wrap(items.get((byte)0x95)).order(ByteOrder.LITTLE_ENDIAN).putInt(hours-24);
        byte[] expired=(byte[])call(N,"buildUihhContainerBytes",cl,items);
        check("reject expired orbit data",!(boolean)call(N,"uihhMatchesDesiredMode",expired,5),"expired");
        ByteBuffer.wrap(items.get((byte)0x95)).order(ByteOrder.LITTLE_ENDIAN).putInt(hours+24);
        byte[] fresh=(byte[])call(N,"buildUihhContainerBytes",cl,items);
        check("restore expiry from cached DAT",(int)call(N,"validatedAgpsMode",fresh,true)==5
                && field("sLastPackedAgpsExpireMs").getLong(null)==315964800000L+(hours+30L)*3600000L,"DAT expiry");
        var baos=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(baos)){for(String sat:List.of("GPS","GLO","GAL","BD")){z.putNextEntry(new ZipEntry("ELPO_"+sat+"_07days.DAT"));z.write(new byte[72]);z.closeEntry();}}
        byte[] packed=(byte[])call(N,"packAgpsZipBytesToUihh",cl,baos.toByteArray(),5);
        check("ELPO filename fallback includes BD",packed.length==32+4*82,(packed.length-32)/82+" of 4");
        boolean full=NotifyWeatherHook.validDfuAck(new byte[]{16,(byte)212,0,32,0,0,0,1},8192,16384);
        boolean partial=NotifyWeatherHook.validDfuAck(new byte[]{16,(byte)212,0,16,0,0,0,1},8192,16384);
        boolean shortAck=NotifyWeatherHook.validDfuAck(new byte[]{16,(byte)212},8192,16384);
        check("D4 full ACK",full,full);
        check("D4 partial ACK must not advance full window",!partial,partial);
        check("D4 ACK lacking byte count must not advance",!shortAck,shortAck);
        check("D4 accepts final ACK",NotifyWeatherHook.validDfuAck(new byte[]{16,(byte)212,0,32,0,0,0,2},8192,8192),"complete");
        check("D4 rejects retry",!NotifyWeatherHook.validDfuAck(new byte[]{16,(byte)212,0,32,0,0,1,1},8192,16384),"retry");
        var active=(TransferGate)field("TRANSFERS").get(null);
        before("l",new Progress(),true);
        long transfer=active.current();
        field("sLastAgpsFlashProgressMs").set(null,System.currentTimeMillis()-21000L);
        android.os.Handler.pending.run();
        check("20 seconds of silence keeps flash reservation",transfer!=0 && active.current()==transfer,active.current());
        long upd=field("sAgpsLastUpdateMs").getLong(null);
        check("unconfirmed flash must not update success timestamp",upd==0,upd);
        field("sAgpsLastUpdateMs").set(null,0L);
        before("f",new Endpoint(),new Packet(),0,new byte[]{7});
        check("missing status must not update success timestamp",field("sAgpsLastUpdateMs").getLong(null)==0,field("sAgpsLastUpdateMs").getLong(null));
        field("sAgpsLastUpdateMs").set(null,0L);
        field("sEnableAgpsFix").set(null,false);
        before("f",new Endpoint(),new Packet(),0,new byte[]{7,1});
        check("turning off during install still releases reservation",active.current()==0,active.current());
        field("sEnableAgpsFix").set(null,true);
        check("valid install completion recorded",field("sAgpsLastUpdateMs").getLong(null)>0,field("sAgpsLastUpdateMs").getLong(null));
        field("sAgpsLastUpdateMs").set(null,1234L);
        before("f",new Endpoint(),new Packet(),0,new byte[]{7,1});
        check("duplicate flash result ignored",field("sAgpsLastUpdateMs").getLong(null)==1234L,"no transfer");
        long downloading=active.beginAgps();
        before("f",new Endpoint(),new Packet(),0,new byte[]{7,1});
        check("old flash result during new download ignored",field("sAgpsLastUpdateMs").getLong(null)==1234L
                && active.finishAgps(downloading),downloading);
        long now=System.currentTimeMillis(),day=86400000L;
        field("sAgpsExpireMs").set(null,now+7*day);field("sAgpsLastUpdateMs").set(null,now-1000);
        byte[] msg=ByteBuffer.allocate(23).order(ByteOrder.LITTLE_ENDIAN).put(new byte[]{4,1,0,9,64}).putLong(now).put(new byte[]{10,64}).putLong(now+3*day).array();
        call(N,"parseWatchEndpoint0AAgpsTimestamps",msg,cl);
        check("new watch expiry replaces previous estimate",field("sAgpsExpireMs").getLong(null)==now+3*day,(field("sAgpsExpireMs").getLong(null)-now)/day+" days");
        field("sLastCompletedAgpsTransferMs").set(null,0L);
        ByteBuffer.wrap(msg).order(ByteOrder.LITTLE_ENDIAN).putLong(5,now-day).putLong(15,now+6*day);
        call(N,"parseWatchEndpoint0AAgpsTimestamps",msg,cl);
        check("stale watch data cannot replace new expiry",field("sAgpsExpireMs").getLong(null)==now+3*day,"unchanged");
        // ZeppFirmwareChecker unit tests
        check("firmware strip leading V",
                "6.5.13.5".equals(ZeppFirmwareChecker.stripLeadingV("V6.5.13.5"))
                && "6.5.13.5".equals(ZeppFirmwareChecker.stripLeadingV("6.5.13.5")),
                ZeppFirmwareChecker.stripLeadingV("V6.5.13.5"));
        check("firmware deviceSource resolution",
                ZeppFirmwareChecker.resolveDeviceSource(9568512, 0, 0) == 9568512
                && ZeppFirmwareChecker.resolveDeviceSource(0, 146, 256) == 9568512
                && ZeppFirmwareChecker.resolveDeviceSource(0, 0, 0) == 9568512,
                ZeppFirmwareChecker.resolveDeviceSource(0, 146, 256));
        check("firmware version comparison",
                ZeppFirmwareChecker.compareVersions("6.5.13.10", "6.5.13.5") > 0
                && ZeppFirmwareChecker.compareVersions("6.5.13.5", "V6.5.13.5") == 0
                && ZeppFirmwareChecker.compareVersions("6.5.13.5", "6.6.0.0") < 0,
                "numeric segments");
        check("firmware changelog cleans summary marker",
                "Line 1\nLine 2".equals(ZeppFirmwareChecker.cleanChangeLog("Line 1\r\nLine 2###summary###short")),
                ZeppFirmwareChecker.cleanChangeLog("Line 1\r\nLine 2###summary###short"));
        check("firmware size formatter",
                "153.3 MB".equals(ZeppFirmwareChecker.formatSize(160717576L))
                && "512 B".equals(ZeppFirmwareChecker.formatSize(512L)),
                ZeppFirmwareChecker.formatSize(160717576L));
        var wi = new ZeppFirmwareChecker.WatchInfo("V6.5.13.5", "", 9568512, 146, 256);
        String qUrl = ZeppFirmwareChecker.buildQueryUrl("https://api-mifit-cn3.zepp.com/", wi, "", Locale.TAIWAN, TimeZone.getTimeZone("Asia/Taipei"));
        check("firmware query URL params",
                qUrl.startsWith("https://api-mifit-cn3.zepp.com/devices/ALL/hasNewVersion?")
                && qUrl.contains("deviceSource=9568512")
                && qUrl.contains("firmwareVersion=6.5.13.5")
                && qUrl.contains("appid=2882303761517383915")
                && !qUrl.contains("userid="),
                qUrl);
        Map<String, Object> upToDateMap = new LinkedHashMap<>();
        upToDateMap.put("ignore", Boolean.FALSE);
        upToDateMap.put("deviceSource", 9568512);
        upToDateMap.put("needUpgradeApp", Boolean.FALSE);
        var rUpToDate = ZeppFirmwareChecker.parseResponseFields(upToDateMap, "6.5.13.5", 9568512, "https://api-mifit.zepp.com", 1000L);
        check("firmware response up-to-date", rUpToDate.ok && !rUpToDate.hasUpdate && rUpToDate.latestVersion.isEmpty(), rUpToDate.hasUpdate);
        Map<String, Object> newFwMap = new LinkedHashMap<>();
        newFwMap.put("ignore", Boolean.FALSE);
        newFwMap.put("upgradeType", 2);
        newFwMap.put("deviceSource", 9568512);
        newFwMap.put("productionSource", 256);
        newFwMap.put("firmwareVersion", "6.6.0.1");
        newFwMap.put("firmwareLength", 160717576L);
        newFwMap.put("firmwareUrl", "https://huami-firmware-cdn.huami.com/fw_6.6.0.1_ota_sign.zip");
        newFwMap.put("firmwareMd5", "abcdef");
        newFwMap.put("changeLog", "更新內容###summary###摘要");
        var rNew = ZeppFirmwareChecker.parseResponseFields(newFwMap, "6.5.13.5", 9568512, "https://api-mifit.zepp.com", 2000L);
        check("firmware response update available",
                rNew.ok && rNew.hasUpdate && "6.6.0.1".equals(rNew.latestVersion)
                && rNew.totalBytes == 160717576L && "更新內容".equals(rNew.changeLog)
                && "fw_6.6.0.1_ota_sign.zip".equals(rNew.primaryFileName),
                rNew.latestVersion);
        newFwMap.put("ignore", Boolean.TRUE);
        var rIgnored = ZeppFirmwareChecker.parseResponseFields(newFwMap, "6.5.13.5", 9568512, "https://api-mifit.zepp.com", 3000L);
        check("firmware response ignore=true suppresses update", rIgnored.ok && !rIgnored.hasUpdate, rIgnored.hasUpdate);
        newFwMap.put("ignore", Boolean.FALSE);
        var rSame = ZeppFirmwareChecker.parseResponseFields(newFwMap, "6.6.0.1", 9568512, "https://api-mifit.zepp.com", 4000L);
        check("firmware response equal version is not an update", rSame.ok && !rSame.hasUpdate, rSame.hasUpdate);
        check("periodic firmware check gate",
                !ZeppFirmwareChecker.shouldRunPeriodicCheck(false, 0L, 100000L, "6.5.13.5")
                && !ZeppFirmwareChecker.shouldRunPeriodicCheck(true, 0L, 100000L, "")
                && ZeppFirmwareChecker.shouldRunPeriodicCheck(true, 0L, 100000L, "6.5.13.5")
                && !ZeppFirmwareChecker.shouldRunPeriodicCheck(true, 1000L, 1000L + 3600000L, "6.5.13.5")
                && ZeppFirmwareChecker.shouldRunPeriodicCheck(true, 1000L, 1000L + ZeppFirmwareChecker.CHECK_INTERVAL_MS, "6.5.13.5"),
                "24h gate");
    }
}
