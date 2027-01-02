import pathlib, os, subprocess, sys, tempfile
d=pathlib.Path(__file__).resolve().parent
project=(pathlib.Path(sys.argv[1]) if len(sys.argv)>1 else d.parent).resolve()
os.chdir(d)
sdk=pathlib.Path(os.environ.get('ANDROID_HOME',str(pathlib.Path(os.environ['LOCALAPPDATA'])/'Android/Sdk')))/'platforms/android-34/android.jar'
if not sdk.exists(): sys.exit(f'Missing Android SDK: {sdk}')
work=tempfile.TemporaryDirectory(prefix='balance2-review-')
tmp=pathlib.Path(work.name)
classes=tmp/'classes'
mocks=tmp/'mock-classes'
files=[str(f) for folder in ['src','xposed_stubs'] for f in (project/folder).rglob('*.java')]
subprocess.run(['javac','-encoding','UTF-8','-cp',str(sdk),'-d',str(classes),*files],check=True)
sources={
'UtilsTelephony': 'package gogolook.callgogolook2.util; public class UtilsTelephony {public enum a { INCOMING }}',
'u9a': '''class i5a { public void onClick(android.view.View v){} }
class baa { String a,b; }
class i6e {}
class t9a { android.text.SpannableString h,i,k; }
public class u9a {
    public t9a a(baa raw,i6e detail,gogolook.callgogolook2.util.UtilsTelephony.a tel,boolean incoming){return null;}
}''',
'Log': 'package android.util; public class Log {public static int i(String tag,String msg){return 0;}public static int e(String tag,String msg,Throwable t){System.err.println(msg);if(t!=null)t.printStackTrace();return 0;}}',
'SystemClock':'package android.os; public class SystemClock {public static long elapsedRealtime(){return 20000L;}}',
'Handler':'package android.os; public class Handler {public static Runnable pending; public Handler(Looper l){} public boolean postDelayed(Runnable r,long t){pending=r;return true;}}',
'Looper':'package android.os; public class Looper {public static Looper getMainLooper(){return null;}}',
'Context':'package android.content; public class Context {}',
'PendingIntent':'package android.app; public class PendingIntent {}',
'Notification':'''package android.app; public class Notification { public android.os.Bundle extras; public Action[] actions; public static class Action {
    public CharSequence title; public PendingIntent actionIntent=new PendingIntent(); public Action(String t){title=t;}
}}''',
'StatusBarNotification':'''package android.service.notification; public class StatusBarNotification {
    public android.app.Notification n=new android.app.Notification();
    public String getPackageName(){return "com.whatsapp";} public android.app.Notification getNotification(){return n;}
}''',
'UserPreferences':'''package com.mc.miband1.model;
public class UserPreferences {
    public static class Weather {public String i=""; public double q,x; public java.util.ArrayList<String> I=new java.util.ArrayList<>(); public Object y; public java.util.ArrayList<Object> z=new java.util.ArrayList<>();}
    public static java.util.function.Consumer<Weather> afterGet;
    public static int depth,maxDepth;
    public static UserPreferences getInstance(android.content.Context ctx){return new UserPreferences();}
    public Weather L7(){
        Weather w=new Weather(); depth++; maxDepth=Math.max(depth,maxDepth);
        try { if(depth<8) afterGet.accept(w); return w; }finally {depth--;}
    }
    public void wv(Weather w){}
}'''
}
for k,v in sources.items(): (tmp/(k+'.java')).write_text(v,encoding="utf-8")
cp=os.pathsep.join([str(mocks),str(classes),str(sdk)])
subprocess.run(['javac','-encoding','UTF-8','-cp',cp,'-d',str(mocks),'Check.java',*map(str,tmp.glob('*.java'))],check=True)
results=[]
# Modern LSPosed distinguishes the system server from the "android" app.
meta=project/'resources/META-INF/xposed'
scope=(meta/'scope.list').read_text(encoding='utf-8').splitlines()
expected={'system','com.mc.amazfit1','com.android.bluetooth','gogolook.callgogolook2','jp.naver.line.android'}
ok=set(scope)==expected and len(scope)==len(expected)
results.append(('PASS' if ok else 'FAIL')+f' modern System Framework and app scopes -> {scope}')
static='staticScope=true' in (meta/'module.prop').read_text(encoding='utf-8').splitlines()
results.append(('PASS' if static else 'FAIL')+' modern static scope enabled')
for cmd in (['java','-Dfile.encoding=UTF-8','-cp',cp,'com.amazfit.balance2fix.Check'],['node','check-ha.cjs',str(project)]):
    results.extend(subprocess.run(cmd,check=True,stdout=subprocess.PIPE,encoding='utf-8').stdout.splitlines())
# Execute only the verification stage of the reviewed PowerShell script with failing test doubles.
build=(project/'build.ps1').read_text(encoding='utf-8-sig')
tail=build[build.index('Write-Host "=== 9. Verifying signed APK'): ]
(tmp/'pass.cmd').write_text('@echo off\nexit /b 0\n')
(tmp/'fail.cmd').write_text('@echo off\necho Simulated verification failure\nexit /b 17\n')
test=tmp/'verify.ps1'
for signer,dexsql in [('fail','pass'),('pass','fail'),('pass','pass')]:
    (tmp/'NotifyBalance2Fix.apk').write_bytes(b'previous')
    (tmp/'signed.apk').write_bytes(b'candidate')
    test.write_text(f"""$ErrorActionPreference = "Stop"
$projDir = $PSScriptRoot
$apksigner = Join-Path $PSScriptRoot "{signer}.cmd"
$dexsql = Join-Path $PSScriptRoot "{dexsql}.cmd"
$finalApk = Join-Path $PSScriptRoot "signed.apk"
"""+tail,encoding="utf-8-sig")
    r=subprocess.run(['powershell','-NoProfile','-ExecutionPolicy','Bypass','-File',str(test)],capture_output=True)
    publish=signer==dexsql=='pass'
    ok=((r.returncode==0)==publish and (b'BUILD SUCCESS' in r.stdout)==publish
        and (tmp/'NotifyBalance2Fix.apk').read_bytes()==(b'candidate' if publish else b'previous'))
    results.append(('PASS' if ok else 'FAIL')+f' APK publication with signer={signer}, dexsql={dexsql} -> exit {r.returncode}')
work.cleanup()
for line in results: print(line)
bad=sum(line.startswith('FAIL ') for line in results)
print(f'{len(results)} checks, {bad} failed, {len(results)-bad} passed')
sys.exit(1 if bad else 0)
