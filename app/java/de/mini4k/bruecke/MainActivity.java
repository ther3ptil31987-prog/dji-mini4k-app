package de.mini4k.bruecke;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/** Mini4K Brücke — native AOA-App. Öffnet die RC-N1C ohne DJI Fly,
 *  sendet Buttons/Arming/Sticks, zeigt Telemetrie + Live-Log. */
public class MainActivity extends Activity {

    static final String TAG = "MINI4K";
    static final String ACT_PERM = "de.mini4k.bruecke.USB_PERMISSION";
    static final int APP = 0x02, FC = 0x03, CAM = 0x01, GIMBAL = 0x04, FUNKB = 0x0e, RC_A9 = 0xa9;

    UsbManager usb;
    UsbAccessory accessory;
    ParcelFileDescriptor pfd;
    FileInputStream in;
    FileOutputStream out;
    final Object wlock = new Object();

    volatile boolean linkAuf = false; final Ladesperre ladesperre = new Ladesperre(); volatile boolean nichtLaden = true;
    volatile boolean scharf = false;              // SCHARF = Start erlaubt + Freigabe-Strom 03/da
    volatile boolean joyStrom = false;            // V-Stick: 03/8e mit 20 Hz
    volatile Steuerung.Modus tempo = Steuerung.Modus.CINE;
    volatile float rx = 0, ry = 0, lx = 0, ly = 0;  // Knueppel rechts/links, -1..1, oben/rechts positiv
    volatile long rechtsMs = 0, linksMs = 0;
    static final double MAX_HOEHE = 119;          // ueber dem Startpunkt; darueber nimmt die App kein Steigen mehr an
    /** Bergmodus: vom Piloten bestaetigt, gilt bis zum Ausschalten oder Beenden der App. Hebt nur die Grenze der App; die Grenze in der Drohne bleibt, wie sie ist. */
    volatile boolean berg = false; private volatile int drohneMax = -1; private boolean hochGewarnt = false;
    double maxHoehe(){ return berg?Flieger.BERG_MAX:MAX_HOEHE; }
    /** Weg zur Mission: so weit darf der erste Punkt (Kreis: die Mitte) hoechstens entfernt sein, einstellbar. */
    static final int ANFLUG_MIN=100, ANFLUG_MAX=5000; volatile int maxAnflug=300;
    void setzeAnflug(int v){ maxAnflug=Math.max(ANFLUG_MIN,Math.min(ANFLUG_MAX,v)); getSharedPreferences("app",0).edit().putInt("maxAnflug",maxAnflug).apply(); }
    static String weit(double v){ return v<1000?Math.round(v)+" m":String.format(java.util.Locale.GERMANY,"%.1f km",v/1000); }
    long lastJoyLog = 0;
    org.json.JSONObject missionJson = null; String missionInfo = null;
    final java.util.concurrent.atomic.AtomicInteger seq = new java.util.concurrent.atomic.AtomicInteger(0x4000);
    int stickCtr = 0;
    long lastDaLog = 0; int lastModus = -1, lastFail = -1; long lastStatus = -1;

    // Telemetrie
    volatile int modus = 0, startFail = 0, akku = 0; volatile boolean motoren = false, simModus = false;
    volatile int ctrlDev = -1, lastCtrlDev = -2; /** Drohne in der Luft (03/43 Statusbit 0x04) */ volatile boolean inLuft = false; private int schalterLage = -1; private volatile long schalterMs = -9999;
    /** Was die Drohne selbst zulaesst, siehe Freigabe. */ final Freigabe freigabe = new Freigabe(); private final Wache wache = new Wache(); private boolean freiGemeldet = false, flog = false;
    /** Fehlt der Drohne die Freigabe von DJI Fly? */ boolean gesperrt(){ return freigabe.fehlt(uhr()); }
    /** Grenze der App ohne Freigabe (seit 5.4), fuer die Karten: {Breite, Laenge, Radius in m} um den Startpunkt, vor dem Setzen um die Drohne. null = freigegeben oder unbekannt. */
    double[] freigabeKreis(){ if(!gesperrt()) return null; if(heimOk&&(heimLat!=0||heimLon!=0)) return new double[]{heimLat,heimLon,Freigabe.KREIS}; return frisch(osdMs)&&sats>=6&&(lat!=0||lon!=0)?new double[]{lat,lon,Freigabe.KREIS}:null; }
    /** Zeichnet diese Grenze als gelben Kreis. x, y = Mitte, r = Radius, alles in Pixeln; d = Dichte. */
    static void maleKreis(android.graphics.Canvas c,android.graphics.Paint p,float x,float y,float r,float d){ p.setPathEffect(null); p.setStyle(android.graphics.Paint.Style.FILL); p.setColor(0x16ffb02e); c.drawCircle(x,y,r,p); p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(4.5f*d); p.setColor(0xaa14181d); c.drawCircle(x,y,r,p); p.setStrokeWidth(2.5f*d); p.setColor(0xffffb02e); c.drawCircle(x,y,r,p); p.setStyle(android.graphics.Paint.Style.FILL); }
    /** Warum die Drohne die App hier nicht annehmen wird, oder null. */ String abweisung(){ return freigabe.warum(uhr(),entfernung()); }
    /** Wurde eben der Schalter C/N/S umgelegt? Dabei nimmt die Drohne der App die Steuerung ab. */ private boolean schalterEben(){ return uhr()-schalterMs<1500; }
    volatile double kurs = Double.NaN, vNord = 0, vOst = 0; long lastKursLog = 0;   // Grad, m/s (03/43 Bytes 28, 18, 20)
    volatile double nick = 0, roll = 0;   // Fluglage der Drohne aus 03/43 Bytes 24/26 (i16/10 Grad), an eigenen Aufnahmen bestaetigt; nur Anzeige
    volatile boolean rcWeg=false;
    private byte kamByte0; private volatile long kamModusMs=0;
    volatile double hoehe = 0, lat = 0, lon = 0; volatile int sats = 0; volatile long karteFrei = -1; /** So viele Fotos passen laut Drohne noch auf die Karte, -1 = unbekannt */ volatile long fotosFrei = -1; volatile boolean filmt = false;
    static String ctrlName(int d){ switch(d){ case 0:return "RC"; case 1:return "APP"; case 2:return "ONBOARD"; case 3:return "CAM"; case -1:return "?"; default:return "0x"+Integer.toHexString(d); } }

    Map<String, String> namen = new HashMap<>();
    byte[] daTail = hexToBytes("a201000034178c0062d81a00");
    byte[] ka0101 = hexToBytes("0000000000240000002400");

    final BildTeiler teiler = new BildTeiler(); final Livebild livebild = new Livebild(); final LiveServer live = new LiveServer();
    volatile long bildMs = 0;
    // Anzeigewerte samt Zeitpunkt des letzten Empfangs (Quellen: 03/43, 03/44, 06/1e, 07/19, 09/08, 09/21, 09/36)
    volatile long osdMs, akkuMs, rcAkkuMs, funkAufMs, funkAbMs, kanalMs, rateMs;
    volatile int rcAkku, funkAuf, funkAb, kanal, gpsStufe; volatile float rate, spannung; volatile String land; volatile double vRunter, heimLat, heimLon; volatile boolean heimOk;
    /** Laufzeit in ms. Sie springt nie; die Uhrzeit des Geraets darf sich im Flug stellen, ohne dass ein Schutz falsch rechnet. */
    static long uhr(){ return android.os.SystemClock.elapsedRealtime(); }
    boolean frisch(long ms){ return ms>0&&uhr()-ms<5000; }
    /** Funknorm aus dem gemeldeten Laendercode abgeleitet (EU = CE, USA = FCC), nur Anzeige. */
    static String norm(String l){ return "AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI ES SE NO IS LI CH".contains(l)?" · CE":l.equals("US")?" · FCC":""; }
    private float[] zuHeim(){ if(!heimOk||!frisch(osdMs)||sats<6||(lat==0&&lon==0)||(heimLat==0&&heimLon==0)) return null;
        float[] e=new float[2]; android.location.Location.distanceBetween(lat,lon,heimLat,heimLon,e); return e; }
    double entfernung(){ float[] e=zuHeim(); return e==null?-1:e[0]; }
    double richtungHeim(){ float[] e=zuHeim(); return e==null?0:e[1]; }

    Anzeige leiste, daten, kInfo; View bildFlaeche; LinearLayout kopf, links, rechts, notReihe, karte, kameraWahl, blatt, blattInhalt, blattReiter; android.widget.FrameLayout wurzel;
    RundKnopf kMess, kScharf, kFlug, kVStick, kMission, kKamera; Ausloeser ausloeser; TextView kameraText, meldung, log; ScrollView logScroll;
    volatile int kameraModus=0; int reiter=-1; long filmAb=0; boolean stickSicht=false;              // Kamera: 0 Foto, 1 Video, 2 Reihe
    volatile double[][] missionPunkte=null; final java.util.List<Runnable> blattWerte=new java.util.ArrayList<>();
    StickView padL, padR; Planer planer; Sicht sicht; Folgen folgen; Rahmen rahmen; RundKnopf kFolgen; /** Kameraneigung aus 04/05 in Grad, negativ = nach unten */ volatile double gimbal=0; volatile long gimbalMs=0, radMs=0;
    Wasserwaage waage; Minikarte minikarte; boolean zeigeKarte=true, zeigeSoll=true, zeigeWaage=true; volatile boolean karteSichtbar=false;
    final Gimbal kipp=new Gimbal(new Gimbal.Draht(){ public void tempo(int v){ sende(APP,GIMBAL,0x00,0x04,0x0c,Gimbal.paket(v),null); } public double ist(){ return gimbal; } public long alter(){ return uhr()-gimbalMs; }
        public boolean verbunden(){ return linkAuf; } public boolean raedchen(){ return amRad(); } public void melde(String t){ sys(t); } });
    /** Kamera neigen. Waehrend Mission, Verfolgung und Programmen nicht: Die rechnen mit der Neigung. */
    /** Dreht der Pilot gerade am Kamera-Raedchen? */ boolean amRad(){ return radMs>0&&uhr()-radMs<500; } boolean gimbalDa(){ return gimbalMs>0&&uhr()-gimbalMs<=500; }
    void neige(double grad){ if(!linkAuf||uhr()-gimbalMs>1000){ sys("Drohne nicht verbunden"); return; } if(flieger.fliegt){ sys("Erst die Automatik beenden"); return; } sys("Kamera fährt auf "+Math.round(grad)+"°"); kipp.fahre(grad); }
    StringBuilder logBuf = new StringBuilder();
    Handler ui = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); Flieger.deckel = Flieger.HOCH_MAX;        // gilt fuer den ganzen Prozess, der Bergmodus aber nur bis zum Schliessen der App
        usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        ladeNamen();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        java.io.File pf=getExternalFilesDir("flug"); Protokoll.an(pf!=null?pf:new java.io.File(getFilesDir(),"flug")); Protokoll.i(TAG,"APP "+version()+" auf "+android.os.Build.MODEL+", Android "+android.os.Build.VERSION.RELEASE);
        BildTeiler.diag=x->Protokoll.i(TAG,x); Sprache.fuss=getSharedPreferences("app",0).getBoolean("fuss",false); ansagen=getSharedPreferences("app",0).getBoolean("ansagen",false); flugbuch=Flugbuch.lies(getSharedPreferences("flugbuch",0).getString("buch",null)); if(ansagen) ttsAn(); sicht=new Sicht(this); toene=getSharedPreferences("app",0).getBoolean("toene",true); nichtLaden=getSharedPreferences("app",0).getBoolean("nichtLaden",true); maxAnflug=Math.max(ANFLUG_MIN,Math.min(ANFLUG_MAX,getSharedPreferences("app",0).getInt("maxAnflug",300))); zeigeKarte=getSharedPreferences("app",0).getBoolean("karte",true); zeigeSoll=getSharedPreferences("app",0).getBoolean("soll",true); zeigeWaage=getSharedPreferences("app",0).getBoolean("waage",true); waermeAn();
        Sprache.lade(this); if(flach()){ Schrift.handy(); if(android.os.Build.VERSION.SDK_INT>=28){ android.view.WindowManager.LayoutParams wl=getWindow().getAttributes(); wl.layoutInDisplayCutoutMode=android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; getWindow().setAttributes(wl); } }
        setContentView(baueUI());
        holeMission(); zeige(); ui.postDelayed(takt, 500);

        // Root: DJI Fly beenden, damit es den Accessory nicht greift (best effort).
        rootStopFly();

        IntentFilter f = new IntentFilter(ACT_PERM);
        f.addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED);
        registerReceiver(permReceiver, f, Context.RECEIVER_NOT_EXPORTED);

        messWieder(); starteSender();
        pruefeAccessory(getIntent()); if (belegt) verbinde(1);        // DJI Fly wird gerade erst beendet: gleich noch einmal
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); pruefeAccessory(i); }

    @Override protected void onDestroy() {
        super.onDestroy(); senderAn=false; if(isFinishing()&&Rekorder.an()){ messMerke(false); Rekorder.ende(1500); }
        try { unregisterReceiver(permReceiver); } catch (Exception e) {}
        sicht.ende(); planer.daten.ende(); if(minikarte!=null) minikarte.ende(); ui.removeCallbacks(takt); live.stopp(); livebild.stopp(); schliesse(); kamThread.shutdownNow(); befehle.shutdownNow(); if(ton!=null) ton.release(); waermeAus(); ortAus(); if(tts!=null){ try { tts.shutdown(); } catch(RuntimeException e){} tts=null; } if(vd!=null) sichereVd(); sichereBuch();
    }
    @Override protected void onStop(){ super.onStop(); vorn=false; kipp.halt(); if(planer!=null) planer.merke(); flieger.anhalten("App nicht mehr im Vordergrund: angehalten."); if(joyStrom){ padL.los(); padR.los(); vstickAus("App nicht mehr im Vordergrund: Controller steuert"); } }
    /** Zurueck schliesst Planer oder Blatt; die App selbst bleibt bei laufenden Motoren offen. */
    @Override public void onBackPressed(){ if(karte.getVisibility()==View.VISIBLE) karteZu(); else if(reiter>=0) blattZu(); else if(planer.offen()) planer.zu(); else if(motoren) sys("Im Flug bleibt die App offen"); else super.onBackPressed(); }
    @Override public void onWindowFocusChanged(boolean da){ super.onWindowFocusChanged(da); if(da) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION); }

    // ---- Accessory öffnen -----------------------------------------------------
    void pruefeAccessory(Intent intent) {
        UsbAccessory acc = null;
        if (intent != null) acc = (UsbAccessory) intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY);
        if (acc == null) {
            UsbAccessory[] list = usb.getAccessoryList();
            if (list != null && list.length > 0) acc = list[0];
        }
        if (acc == null) { sys("Kein Accessory gefunden — RC-N1C eingesteckt?"); return; }
        accessory = acc;
        if (usb.hasPermission(acc)) oeffne(acc);
        else {
            sys("Frage USB-Berechtigung an …");
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent(ACT_PERM).setPackage(getPackageName()),
                    (android.os.Build.VERSION.SDK_INT>=31 ? PendingIntent.FLAG_MUTABLE : 0) | PendingIntent.FLAG_UPDATE_CURRENT);   // veraenderlich: Android traegt die Antwort ein
            usb.requestPermission(acc, pi);
        }
    }

    final BroadcastReceiver permReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (ACT_PERM.equals(a)) {
                UsbAccessory acc = (UsbAccessory) i.getParcelableExtra(UsbManager.EXTRA_ACCESSORY);
                if (acc == null) acc = accessory;
                if (acc != null && (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) || usb.hasPermission(acc))) oeffne(acc);
                else sys("USB-Berechtigung abgelehnt.");
            } else if (UsbManager.ACTION_USB_ACCESSORY_DETACHED.equals(a)) {
                sys("Accessory abgezogen."); schliesse();
            }
        }
    };

    /** Eine andere App (DJI Fly) hielt den Controller beim Oeffnen noch fest. */ private boolean belegt = false;
    synchronized void oeffne(UsbAccessory acc) {
        if (linkAuf) return; belegt = false;
        try {
            pfd = usb.openAccessory(acc);
            if (pfd == null) { belegt = true; sys("Controller noch belegt: DJI Fly schließen"); return; }
            in = new FileInputStream(pfd.getFileDescriptor());
            out = new FileOutputStream(pfd.getFileDescriptor());
            linkAuf = true; schreibt = 0; final int g = ++verbindung; final FileInputStream strom = in;
            sys("Link OFFEN — Controller verbunden."); ladesperre.setze(nichtLaden);
            new Thread(() -> leser(g, strom), "leser").start();
            // Kein Init senden: die 69 Init-Pakete von DJI Fly loesen "May run simulator" (0x13) aus, der Start braucht sie nicht.
            startForegroundService(new Intent(this, Dienst.class));
        } catch (Exception e) { sys("Öffnen fehlgeschlagen: " + e); }
    }

    /** Nummer der Verbindung: Ein alter Lesethread darf eine neue Verbindung nicht schliessen. */
    private volatile int verbindung = 0;
    synchronized void schliesse(int g) { if (g == verbindung) schliesse(); }
    synchronized void schliesse() {
        verbindung++; schalterLage=-1;
        ladesperre.setze(false); flieger.ende(); linkAuf = false; joyStrom = false; scharf = false; zeige();
        try { stopService(new Intent(this, Dienst.class)); } catch (Exception e) {}
        try { if (pfd != null) pfd.close(); } catch (Exception e) {}
        in = null; out = null; pfd = null;
    }

    // ---- Senden ---------------------------------------------------------------
    /** Befehle aus der Bedienung laufen ueber einen eigenen Thread: Nimmt der Controller nichts an, bleibt die Oberflaeche bedienbar. Was laenger als 1 s wartet, verfaellt, statt verspaetet anzukommen. */
    private final java.util.concurrent.ExecutorService befehle = java.util.concurrent.Executors.newSingleThreadExecutor(); private final Thread uiFaden = Looper.getMainLooper().getThread();
    int nummer() { int s; do s = seq.getAndIncrement() & 0xffff; while (s == 0); return s; }
    void sende(int src, int dst, int typ, int cset, int cid, byte[] daten, String was) {
        if (!linkAuf) return;
        if (Thread.currentThread() != uiFaden) { sendeNr(nummer(), src, dst, typ, cset, cid, daten, was); return; }
        final long ab = uhr(); final int g = verbindung;
        try { befehle.execute(() -> { if (g == verbindung) schreibe(ab + 1000, nummer(), src, dst, typ, cset, cid, daten, was); }); } catch (java.util.concurrent.RejectedExecutionException e) {}
    }
    /** Beginn des laufenden Schreibens, 0 = keins. */ private volatile long schreibt = 0;
    void sendeNr(int s, int src, int dst, int typ, int cset, int cid, byte[] daten, String was) { schreibe(Long.MAX_VALUE, s, src, dst, typ, cset, cid, daten, was); }
    /** bis = danach nicht mehr senden */
    void schreibe(long bis, int s, int src, int dst, int typ, int cset, int cid, byte[] daten, String was) {
        if (!linkAuf) return;
        final int g = verbindung;
        byte[] frame = Duml.usbFrame(Duml.bauen(src, dst, s, typ, cset, cid, daten));
        try {
            synchronized (wlock) { if (uhr() > bis) { sys((was == null ? "Befehl" : was) + " nicht gesendet: Controller nimmt nichts an"); return; } FileOutputStream o = out; if (o != null) { schreibt = uhr(); long ab = Rekorder.uhrUs.getAsLong(); try { o.write(frame); Rekorder.gesendet(ab, frame); } finally { schreibt = 0; } } }
            if (was != null) {
                logLine("TX", String.format("%02x->%02x %s/%02x %s d=%s",
                    src, dst, h2(cset), cid, was, daten == null ? "" : Duml.hex(daten, 10)));
                Protokoll.i(TAG, String.format("TX %02x->%02x %s/%02x %s d=%s len=%d",
                    src, dst, h2(cset), cid, was, Duml.hex(frame, frame.length), frame.length));
            }
        } catch (Exception e) { if (g != verbindung) return; sys("Schreibfehler: " + e); new Thread(() -> schliesse(g), "trennen").start(); }        // nie hier schliessen: Der Aufrufer haelt vielleicht die Sperre des Fliegers
    }
    static String h2(int v){ return Duml.hex(new byte[]{(byte)v}, 1); }

    void sendeDa() {
        // DJIs 03/da-Zaehler ist die Geraete-Laufzeit in ms (monotone Uhr),
        // NICHT Epoch. Dieselbe Uhr nutzen -> automatisch synchron, kein Offset.
        long ctr = android.os.SystemClock.elapsedRealtime();
        byte[] d = new byte[17];
        d[0] = 0x0d;
        d[1] = (byte)(ctr & 0xff); d[2] = (byte)((ctr>>8)&0xff); d[3]=(byte)((ctr>>16)&0xff); d[4]=(byte)((ctr>>24)&0xff);
        System.arraycopy(daTail, 0, d, 5, 12);
        sende(APP, FC, 0x40, 0x03, 0xda, d, null);
        long now = uhr();
        if (now - lastDaLog > 1000) { lastDaLog = now;
            Protokoll.i(TAG, "DA ctr=" + ctr + " d=" + Duml.hex(d, 17)); }
    }
    void sendeGps() {
        long u = System.currentTimeMillis()/1000;
        byte[] d = new byte[13];
        d[0]=0x03;
        putLE(d,1,0x2203a905); putLE(d,5,0x0099cfdd); putLE(d,9,(int)u);
        sende(APP, FC, 0x40, 0x03, 0x20, d, null);
    }
    void sendePing(){ sende(APP, FUNKB, 0x00, 0x00, 0x00, null, null); }
    void sendeLink(){ sende(APP, FUNKB, 0x00, 0x01, 0x01, ka0101, null); }

    static final byte[] NEUTRAL = {0x01,0x0d,0,0,0x04,0x20,0,0x01,0x08,0x40,0,0x02,0,0,
            0x06,0x55,0x01,0x04,0x56,0x08,0x46,(byte)0xf8,0x12,0,0,0,0,0};
    /** Neutrale Knueppel (01/0a) als Lebenszeichen, solange SCHARF an und V-Stick aus ist. */
    void sendeNeutral() {
        byte[] buf = NEUTRAL.clone();
        for (int k=0;k<4;k++) setBits(buf, 24+k*11, 11, 1024);
        stickCtr++;
        buf[20]=(byte)(stickCtr&0xff); buf[21]=(byte)((stickCtr>>8)&0xff); buf[22]=(byte)((stickCtr>>16)&0xff);
        sende(APP, RC_A9, 0x00, 0x01, 0x0a, buf, null);
    }
    private long flugLog=0;
    void sendeFlug(float[] w){ sende(APP,FC,0x00,0x03,0x8e,Steuerung.paket(w),null); long t=uhr(); if(t-flugLog>=250){ flugLog=t;
        Protokoll.i(TAG,String.format(java.util.Locale.ROOT,"FLUG vor=%.2f rechts=%.2f hoch=%.2f gier=%.1f | kurs=%.1f vN=%.1f vO=%.1f vR=%.1f hoehe=%.1f modus=%d ctrlDev=%d punkt=%d%s",w[0],w[1],w[2],w[3],kurs,vNord,vOst,vRunter,hoehe,modus,ctrlDev,flieger.erreicht,flugOrt()+sicht.spurText())); } }
    /** Ort in Metern ab Startpunkt, damit im Protokoll keine Koordinaten stehen. */
    private String flugOrt(){ if(!heimOk||(heimLat==0&&heimLon==0)) return ""; double[] m=Flieger.meter(heimLat,heimLon,lat,lon); return String.format(java.util.Locale.ROOT," ost=%.1f nord=%.1f akku=%d sats=%d osdAlter=%d",m[0],m[1],akku,sats,uhr()-osdMs); }
    /** Spotlight (seit 5.4): Im Handflug mit den Bildschirmknueppeln haelt die App Drehung und Kamera auf dem angetippten Ziel; geflogen wird von Hand. Nach jedem App-Start aus. */
    volatile boolean spot = false; private boolean spotAn = false;
    // ---- Ort dieses Geraets (seit 5.4), fuer "Dem Geraet folgen" ----
    private volatile double[] geraetRoh; private android.location.LocationListener ortHorcher;
    /** {Breite, Laenge, Genauigkeit in m, Alter in ms} oder null. */
    double[] geraetOrt(){ double[] g=geraetRoh; return g==null?null:new double[]{g[0],g[1],g[2],uhr()-g[3]}; }
    /** Ortung einschalten. false, wenn die Erlaubnis fehlt (dann wird gefragt) oder das GPS des Geraets aus ist. */
    boolean ortAn(){ if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){ requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION},9); sys("Standort erlauben, dann noch einmal tippen"); return false; }
        if(ortHorcher!=null) return true;
        try { android.location.LocationManager lm=(android.location.LocationManager)getSystemService(LOCATION_SERVICE); if(!lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)){ sys("Das GPS dieses Geräts ist aus: in den Einstellungen einschalten"); return false; }
            ortHorcher=new android.location.LocationListener(){ public void onLocationChanged(android.location.Location o){ geraetRoh=new double[]{o.getLatitude(),o.getLongitude(),o.hasAccuracy()?o.getAccuracy():99,uhr()}; } public void onStatusChanged(String p,int s,android.os.Bundle b){} public void onProviderEnabled(String p){} public void onProviderDisabled(String p){} };
            lm.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER,500,0,ortHorcher,Looper.getMainLooper()); return true; }
        catch(Exception e){ ortHorcher=null; sys("Ortung nicht möglich: "+e.getMessage()); return false; } }
    void ortAus(){ android.location.LocationListener h=ortHorcher; ortHorcher=null; geraetRoh=null; if(h!=null) try { ((android.location.LocationManager)getSystemService(LOCATION_SERVICE)).removeUpdates(h); } catch(Exception e){} }
    void sendeJoy() {
        long now = uhr();
        boolean r = now-rechtsMs<400, l = now-linksMs<400;      // Totmann je Knueppel: ohne frische Beruehrung neutral
        float[] w = Steuerung.werte(tempo, r?rx:0, r?ry:0, l?ly:0, l?lx:0);
        if (spot) { float[] z = Math.abs(l?lx:0) > 0.3f ? null : sicht.spot(); if (z != null) { w[3] = z[0]; sicht.kamera(z[1], 0); spotAn = true; } else if (spotAn) { spotAn = false; kipp.folge(Double.NaN, 0); } }      // Spotlight: Die App dreht und neigt die Kamera aufs Ziel; ein deutlicher Ausschlag am Drehknueppel hat Vorrang
        if (hoehe>maxHoehe() && w[2]>0) w[2]=0;
        byte[] d = Steuerung.paket(w);
        sende(APP, FC, 0x00, 0x03, 0x8e, d, null);              // DJI: NEEDACK.NO, also keine Quittung erwarten
        if (now - lastJoyLog > 500) { lastJoyLog = now;
            Protokoll.i(TAG, String.format(java.util.Locale.ROOT, "JOY %s vor=%.2f rechts=%.2f hoch=%.2f gier=%.1f | hoehe=%.1f ctrlDev=%d modus=%d",
                tempo.name, w[0], w[1], w[2], w[3], hoehe, ctrlDev, modus)); }
    }

    // ---- Mission / Virtual-Stick-Prozedur -------------------------------------
    /** Sendet und wartet auf die FC-Quittung (Byte 0). -256 = Timeout. Die Drohne wiederholt in der Quittung die Nummer der Anfrage (alle 1849 Quittungen in vier Mitschnitten), daran wird sie zugeordnet. */
    private static final class Quittung { int wert=-256; byte[] daten; }
    private final java.util.Map<Integer,Quittung> offen = new java.util.HashMap<>();
    int sendeMitAck(int dst,int typ,int cset,int cid,byte[] d,String label,int timeoutMs){ return frageFc(dst,typ,cset,cid,d,label,timeoutMs).wert; }
    /** Hoehengrenze in der Drohne nur lesen (03/f8, Parameter g_config.flying_limit.max_height_0, wie DJI Fly in den eigenen Mitschnitten). -1 = keine Antwort. */
    private int liesDrohneMax(){ byte[] n={(byte)0x8a,0x23,0x71,0x03}, a=frageFc(FC,0x40,0x03,0xf8,n,"HOEHENGRENZE LESEN",700).daten; if(a==null||a.length<7||a[0]!=0) return -1; for(int i=0;i<4;i++) if(a[1+i]!=n[i]) return -1; return (a[5]&0xff)|((a[6]&0xff)<<8); }
    private Quittung frageFc(int dst,int typ,int cset,int cid,byte[] d,String label,int timeoutMs){
        final int nr=nummer(); final Quittung a=new Quittung(); synchronized(offen){ offen.put(nr,a); }
        try { sendeNr(nr,APP,dst,typ,cset,cid,d,label); long ende=uhr()+timeoutMs, r;
            synchronized(offen){ while(a.wert==-256&&(r=ende-uhr())>0) offen.wait(r); return a; } }
        catch(InterruptedException e){ return a; } finally { synchronized(offen){ offen.remove(nr); } }
    }
    private void quittung(Duml.Paket p){ synchronized(offen){ Quittung a=offen.get(p.seq); if(a!=null){ a.daten=p.daten; a.wert=p.daten.length>0?p.daten[0]&0xff:0; offen.notifyAll(); } } }
    static int endeCode(String s){ return "gohome".equals(s)?1:"land".equals(s)?2:0; }

    static final int REQ_MISSION = 7, REQ_EXPORT = 8; private volatile String exportText;
    /** Plan als KML oder Litchi-CSV speichern (seit 5.4); Android fragt, wohin. */
    void exportiere(double[][] wp,boolean foto,double tempo,boolean kml){
        if(motoren||flieger.fliegt){ sys("Datei nur am Boden speichern (Motoren aus)"); return; }
        exportText=kml?Tausch.kml(wp,"Mission"):Tausch.litchi(wp,foto,tempo);
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(kml?"application/vnd.google-earth.kml+xml":"text/comma-separated-values").putExtra(Intent.EXTRA_TITLE,kml?"mission.kml":"mission.csv");
        try { startActivityForResult(i, REQ_EXPORT); } catch(Exception e){ sys("Dateiauswahl fehlt: "+e); } }
    /** Öffnet Androids Dateiauswahl (Downloads) für eine Missionsdatei aus dem Planer. */
    void ladeMission(){
        // Hinter der Dateiauswahl kann Android die App bei vollem RAM beenden -> im Flug waere die Steuerung weg.
        if(motoren||flieger.fliegt){ sys("Datei nur am Boden laden (Motoren aus)"); return; }
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
            android.provider.DocumentsContract.buildDocumentUri("com.android.providers.downloads.documents","downloads"));
        try { startActivityForResult(i, REQ_MISSION); } catch(Exception e){ sys("Dateiauswahl fehlt: "+e); }
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req==REQ_EXPORT){ final String t=exportText; exportText=null; if(res!=RESULT_OK||data==null||data.getData()==null||t==null) return; final android.net.Uri ziel=data.getData();
            new Thread(()->{ try(java.io.OutputStream o=getContentResolver().openOutputStream(ziel)){ o.write(t.getBytes("UTF-8")); sys("Datei gespeichert"); } catch(Exception e){ sys("Datei NICHT gespeichert: "+e.getMessage()); } },"export").start(); return; }
        if(req!=REQ_MISSION || res!=RESULT_OK || data==null || data.getData()==null) return;
        final android.net.Uri uri=data.getData();
        new Thread(()->{
            flieger.ende(); flieger.erreicht=0; missionJson=null; missionInfo=null; missionPunkte=null;     // nie eine alte Mission scharf lassen
            try {
                java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream(); byte[] b=new byte[8192]; int n;
                try(InputStream is=getContentResolver().openInputStream(uri)){
                    while((n=is.read(b))>0){ o.write(b,0,n); if(o.size()>1000000) throw new Exception("Datei zu groß"); } }
                final String text=o.toString("UTF-8"); final java.util.List<double[]> fremd=Tausch.lies(text);
                if(fremd!=null){ ui.post(()->{ if(!planer.offen()) planerAuf(); if(planer.offen()) planer.importiere(fremd); }); Protokoll.i(TAG,"MISSION IMPORT KML/CSV, "+fremd.size()+" Punkte"); return; }      // fremde Formate gehen in den Planer, nicht direkt in die Luft
                org.json.JSONObject m=new org.json.JSONObject(text);
                String info=pruefeMission(m);
                missionJson=m; missionInfo=info; missionPunkte=punkte(m); merkeMission(); sys("Mission geladen: "+info); Protokoll.i(TAG,"MISSION IMPORT ok: "+info);
            } catch(Exception e){ sys("Datei NICHT geladen: "+e.getMessage()); Protokoll.i(TAG,"MISSION IMPORT abgelehnt: "+e.getMessage()); }
        },"mission-import").start();
    }
    /** Mission aus dem Planer uebernehmen, mit derselben Pruefung wie bei einer Datei. */
    void setzeMission(org.json.JSONObject m) throws Exception { flieger.ende(); flieger.erreicht=0; missionJson=null; missionInfo=null; missionPunkte=null; String info=pruefeMission(m); missionJson=m; missionInfo=info; missionPunkte=punkte(m); Protokoll.i(TAG,"MISSION PLAN ok: "+info); merkeMission(); zeige(); }
    void planerAuf(){ if(joyStrom){ sys("Erst V-Stick ausschalten"); return; } blattZu(); kameraWahl.setVisibility(View.GONE); planer.auf(); }
    /** Weg der Mission fuer die Radaranzeige. */
    static double[][] punkte(org.json.JSONObject m) throws Exception {
        if(m.getString("typ").equals("kreis")){ org.json.JSONObject k=m.getJSONObject("kreis"); double la=k.getDouble("lat"),lo=k.getDouble("lon"),r=k.getDouble("radius_m"); double[][] p=new double[37][];
            for(int i=0;i<37;i++){ double a=Math.toRadians(i*10); p[i]=new double[]{la+r*Math.cos(a)/110540,lo+r*Math.sin(a)/(111320*Math.cos(Math.toRadians(la)))}; } return p; }
        org.json.JSONArray w=m.getJSONArray("wegpunkte"); double[][] p=new double[w.length()][]; for(int i=0;i<p.length;i++) p[i]=new double[]{w.getJSONObject(i).getDouble("lat"),w.getJSONObject(i).getDouble("lon")}; return p; }
    static void bereich(String was,double v,double min,double max) throws Exception {
        if(!(v>=min && v<=max)) throw new Exception(was+" "+v+" außerhalb "+min+".."+max); }
    static void ort(double la,double lo) throws Exception {
        bereich("Breite",la,-85,85); bereich("Länge",lo,-180,180);
        if(Math.abs(la)<0.01 && Math.abs(lo)<0.01) throw new Exception("Koordinate 0/0"); }
    /** Prüft eine Planer-Datei und liefert eine Kurzbeschreibung; wirft bei allem Unplausiblen. */
    static String pruefeMission(org.json.JSONObject m) throws Exception {
        String typ=m.getString("typ");
        if(typ.equals("kreis")){
            org.json.JSONObject k=m.getJSONObject("kreis"); ort(k.getDouble("lat"),k.getDouble("lon"));
            bereich("Radius",k.getDouble("radius_m"),5,500); bereich("Höhe",k.getDouble("hoehe_m"),5,120);
            bereich("Winkeltempo",k.getDouble("winkel_degs"),1,30);
            return "Kreis, Radius "+Math.round(k.getDouble("radius_m"))+" m, Höhe "+Math.round(k.getDouble("hoehe_m"))+" m, bis STOPP";
        }
        if(!typ.equals("gitter")) throw new Exception("unbekannter Typ "+typ);
        org.json.JSONArray w=m.getJSONArray("wegpunkte"); int n=w.length();
        bereich("Wegpunkte",n,2,Flieger.MAX); bereich("Tempo",m.getDouble("tempo_ms"),1,15);
        double la0=0,lo0=0,h0=0,weg=0,tief=999,hoch=0; int blick=0;
        for(int i=0;i<n;i++){ org.json.JSONObject p=w.getJSONObject(i); double la=p.getDouble("lat"),lo=p.getDouble("lon");
            ort(la,lo); bereich("Höhe WP"+i,p.getDouble("hoehe"),5,120); tief=Math.min(tief,p.getDouble("hoehe")); hoch=Math.max(hoch,p.getDouble("hoehe")); if(p.has("blick")){ bereich("Blick WP"+i,p.getInt("blick"),-180,180); blick++; } if(p.has("tempo")) bereich("Tempo WP"+i,p.getDouble("tempo"),1,15); if(p.has("neigung")) bereich("Kamera WP"+i,p.getDouble("neigung"),Gimbal.UNTEN,Gimbal.OBEN);
            if(i>0){ float[] e=new float[1]; android.location.Location.distanceBetween(la0,lo0,la,lo,e);
                double s3=Math.hypot(e[0],p.getDouble("hoehe")-h0); bereich("Abstand WP"+(i-1)+"-"+i,s3,0.5,2000); weg+=s3; }      // seit 5.4 zaehlt auch die Hoehe: Die Fassade fliegt senkrecht uebereinander
            la0=la; lo0=lo; h0=p.getDouble("hoehe"); }
        if(m.has("kamerawinkel")) bereich("Kamerawinkel",m.getDouble("kamerawinkel"),Gimbal.UNTEN,Gimbal.OBEN); if(m.optBoolean("video")&&m.has("ruhe")) bereich("Kamerawinkel",ruhe(m),Gimbal.UNTEN,Gimbal.OBEN);
        if(m.has("blickpunkt")){ org.json.JSONObject b=m.getJSONObject("blickpunkt"); ort(b.getDouble("lat"),b.getDouble("lon")); bereich("Höhe des Blickpunkts",b.optDouble("hoehe",0),0,120); }
        if(blick!=0&&blick!=n) throw new Exception("Blickrichtung nur bei "+blick+" von "+n+" Punkten");
        String art=m.optString("aufnahme"); int je=1; if(!art.isEmpty()){ boolean o=art.equals("oblique"); if(!o&&!art.equals("orthofoto")) throw new Exception("unbekannte Aufnahme "+art); bereich("Kamera zwischen den Fotos",ruhe(m),Gimbal.UNTEN,Gimbal.OBEN);
            if(o){ bereich("Kamerawinkel",m.getDouble("neigung"),Gimbal.UNTEN,Gimbal.OBEN); je=jeSchraeg(m); } }
        return m.optString("name","Gitter")+", "+n+" Punkte, "+(je>1?je*n+" Fotos, ":"")+"Höhe "+(hoch-tief<0.5?""+Math.round(hoch):Math.round(tief)+" bis "+Math.round(hoch))+" m, "+Math.round(weg)+" m Weg"+(m.optString("kamera").isEmpty()?"":"\n"+m.optString("kamera"));
    }

    private static double ruhe(org.json.JSONObject m) throws Exception { return m.has("ruhe")?m.getDouble("ruhe"):-10; }
    private static int jeSchraeg(org.json.JSONObject m){ return m.optBoolean("senkrecht")&&m.optDouble("neigung",-45)>Gimbal.UNTEN?5:4; }
    /** Knueppelmeldung des Controllers (06/05, etwa 9 Hz): groesster Ausschlag 0..1. */
    private final java.util.Set<Integer> rcArten=new java.util.HashSet<>();
    volatile double rcAusschlag=0; volatile long rcKnueppelMs=0;
    final Flieger flieger=new Flieger(new Flieger.Drohne(){
        public long jetzt(){ return uhr(); } public long osdMs(){ return osdMs; } public boolean motoren(){ return motoren; } public int modus(){ return rcWeg?modus|0x80:modus; } public int steuert(){ return ctrlDev; } public int akku(){ return akku; } public int sats(){ return sats; }
        public double la(){ return lat; } public double lo(){ return lon; } public double hoehe(){ return hoehe; } public double kurs(){ return kurs; } public double vNord(){ return vNord; } public double vOst(){ return vOst; } public double vHoch(){ return -vRunter; } public long sdFrei(){ return karteFrei; }
        public double drohneWeit(){ return freigabe.weit(uhr()); } public double drohneHoch(){ return freigabe.hoechst(uhr()); } public String abweisung(){ return freigabe.abweisung(uhr(),entfernung()); } public boolean schalter(){ return schalterEben(); }
        public double knueppel(){ return knueppelDa()?rcAusschlag:-1; } public double neigung(){ return gimbalDa()?gimbal:Double.NaN; } public void kamera(double g){ kipp.halte(g); } public boolean raedchen(){ return amRad(); }
        public void foto(){ try{ befehle.execute(()->MainActivity.this.sende(APP,CAM,0x40,0x02,0x01,new byte[]{1},"MISSION FOTO")); }catch(java.util.concurrent.RejectedExecutionException e){} }
        public void melde(String t){ sys(t); Protokoll.i(TAG,"FLIEGER "+t); } public void neu(){ ui.post(()->{ merkeMission(); zeige(); if(reiter==3&&!flieger.fliegt) blattAuf(3); }); }
        public void zurueck(boolean l){ final int h=halt; new Thread(()->{ if(l){ if(h==halt) ui.post(()->{ if(h==halt) landen(); }); return; }
            for(int v=0;v<5&&h==halt&&!joyStrom&&!flieger.fliegt&&linkAuf;v++) if(sendeMitAck(FC,0x40,0x03,0x80,new byte[]{2},"CLOSE_GS",1000)==0) return; if(h==halt&&linkAuf&&!joyStrom&&!flieger.fliegt) sys("Rückgabe nicht bestätigt: STOPP drücken"); },"flieger-zurueck").start(); } });
    boolean knueppelDa(){ return uhr()-rcKnueppelMs<1500; }
    int missionZahl(){ double[][] p=missionPunkte; return p==null?0:p.length; }
    private boolean stueckweise(){ return missionJson!=null&&missionJson.optString("typ").equals("gitter"); }
    private Flieger.Auftrag auftrag(org.json.JSONObject m) throws Exception { Flieger.Auftrag a=new Flieger.Auftrag(); a.nachFoto=kamera.da()&&kamera.format()!=Kamera.JPEG?3000:1000; if(heimOk&&(heimLat!=0||heimLon!=0)) a.heim=new double[]{heimLat,heimLon};       // RAW braucht laenger zum Speichern
        if(m.getString("typ").equals("kreis")){ org.json.JSONObject k=m.getJSONObject("kreis"); double r=k.getDouble("radius_m"); a.wp=new double[0][]; a.kreis=new double[]{k.getDouble("lat"),k.getDouble("lon"),k.getDouble("hoehe_m"),r,"cw".equals(k.optString("richtung","cw"))?1:-1}; a.tempo=Math.max(0.5,Math.toRadians(k.getDouble("winkel_degs"))*r); return a; }
        org.json.JSONArray w=m.getJSONArray("wegpunkte"); a.wp=new double[w.length()][]; a.foto=w.getJSONObject(0).optBoolean("foto",true); a.tempo=m.optDouble("tempo_ms",4); a.ende=endeCode(m.optString("ende","gohome"));
        for(int i=0;i<a.wp.length;i++){ org.json.JSONObject q=w.getJSONObject(i); a.wp[i]=new double[]{q.getDouble("lat"),q.getDouble("lon"),q.getDouble("hoehe"),q.has("blick")?q.getInt("blick"):Double.NaN,q.optDouble("tempo",0),q.has("neigung")?q.getDouble("neigung"):Double.NaN}; }
        if(m.has("blickpunkt")){ org.json.JSONObject b=m.getJSONObject("blickpunkt"); a.poi=new double[]{b.getDouble("lat"),b.getDouble("lon"),b.optDouble("hoehe",0)}; }
        if(kamera.da()) a.belichtet=1000+(long)(1000*Kamera.sekunden(kamera.zeitReal())); aufnahme(m,a); return a; }          // lange Belichtung: so lange stillhalten
    /** Kameraangaben der Missionsdatei. Orthofoto immer senkrecht, auch bei Missionen von vor 4.8; ohne Angabe bleibt die Kamera am Raedchen. */
    static void aufnahme(org.json.JSONObject m,Flieger.Auftrag a) throws Exception { String art=m.optString("aufnahme");
        if(m.has("kamerawinkel")){ a.neigung=a.ruhe=m.getDouble("kamerawinkel"); return; }                // Fassade: fester Winkel beim Foto und dazwischen
        if(!a.foto){ if(m.optBoolean("video")&&m.has("ruhe")) a.ruhe=ruhe(m); return; }                    // Video ueber Flaeche oder Korridor: Die App haelt den Winkel
        if(art.isEmpty()&&!m.optString("kamera").startsWith("Kamera senkrecht")) return;
        a.neigung=Gimbal.UNTEN; a.ruhe=ruhe(m); if(art.equals("oblique")){ a.schraeg=true; a.senkrecht=jeSchraeg(m)==5; a.neigung=m.getDouble("neigung"); } }
    /** Bleibt die Mission ab Punkt ab im eigenen Flugzaun, samt Anflug und Heimweg? null = ja oder kein Zaun. */
    String zaunPasst(Flieger.Auftrag a,int ab){ if(Flieger.zaunFeld==null) return null; java.util.List<double[]> l=new java.util.ArrayList<>(); l.add(new double[]{lat,lon});
        if(a.kreis!=null) for(int i=0;i<=36;i++){ double w=Math.toRadians(i*10); l.add(new double[]{a.kreis[0]+a.kreis[3]*Math.cos(w)/110540,a.kreis[1]+a.kreis[3]*Math.sin(w)/(111320*Math.cos(Math.toRadians(a.kreis[0])))}); }
        else { for(int i=Math.max(0,ab);i<a.wp.length;i++) l.add(a.wp[i]); if(a.ende==1&&a.heim!=null) l.add(a.heim); } return Flieger.zaunPasst(l); }
    /** Traegt ein Punkt eine eigene Kameraneigung (ohne Foto)? */ static boolean eigeneNeigung(Flieger.Auftrag a){ if(a.foto||a.wp==null) return false; for(double[] w:a.wp) if(w.length>5&&!Double.isNaN(w[5])) return true; return false; }
    /** Mission und Fortschritt ueberleben Akkuwechsel und Neustart der App; in der Drohne gilt sie danach nie als geladen. */
    private String gemerkt=""; private org.json.JSONObject gemerktJson=null;
    private synchronized void merkeMission(){ String k=flieger.erreicht+""; if(missionJson==gemerktJson&&k.equals(gemerkt)) return; android.content.SharedPreferences.Editor e=getSharedPreferences("mission",0).edit().putInt("erreicht",flieger.erreicht); if(missionJson!=gemerktJson){ if(missionJson==null) e.remove("json"); else e.putString("json",missionJson.toString()); } e.apply(); gemerkt=k; gemerktJson=missionJson; }
    private void holeMission(){ android.content.SharedPreferences p=getSharedPreferences("mission",0); String j=p.getString("json",null); if(j==null) return; int bis=p.getInt("erreicht",0); try { org.json.JSONObject m=new org.json.JSONObject(j); setzeMission(m); flieger.erreicht=Math.max(0,Math.min(bis,missionZahl())); merkeMission(); } catch(Exception e){ Protokoll.i(TAG,"MISSION verworfen: "+e.getMessage()); } }

    /** Mission oder Kreis selbst abfliegen: alles pruefen, nachfragen, dann losfliegen. */
    void missionStart(){
        if(missionJson==null){ sys("Erst eine Mission planen oder laden"); return; }
        if(!scharf){ sys("Erst entsichern: Schloss antippen"); return; }
        if(joyStrom){ sys("Erst V-Stick ausschalten"); return; } if(flieger.fliegt){ sys("Es läuft schon ein Flug"); return; }
        if(!motoren||hoehe<1.5){ sys("Start nur in der Luft, ab 1,5 m"); return; }
        if(modus==12||modus==33||modus==15){ sys("Erst Landung oder Rückflug beenden"); return; } String nein=sicht.auto(); if(nein==null) nein=abweisung(); if(nein!=null){ sys(nein); return; }
        if(sats<8||(lat==0&&lon==0)){ sys("Zu wenig GPS ("+sats+" Satelliten)"); return; }
        int noetig=Math.max(Flieger.AKKU_START,Reserve.noetig(Math.max(0,entfernung()),hoehe)+2); if(!frisch(akkuMs)||akku<noetig){ sys("Akku zu leer für eine Mission: "+akku+" %, nötig sind "+noetig+" %"); return; }
        try { final Flieger.Auftrag a=auftrag(missionJson); final boolean stellt=!Double.isNaN(a.ruhe)||a.poi!=null||eigeneNeigung(a); if(stellt&&!gimbalDa()){ sys("Kamera meldet ihre Neigung nicht"); return; }
            final boolean kreis=!stueckweise(); int ab=kreis?0:Flieger.ab(flieger.erreicht,missionZahl()); org.json.JSONObject z=kreis?missionJson.getJSONObject("kreis"):missionJson.getJSONArray("wegpunkte").getJSONObject(ab);
            float[] e=new float[1]; android.location.Location.distanceBetween(lat,lon,z.getDouble("lat"),z.getDouble("lon"),e);
            if(e[0]>maxAnflug){ sys("Zu weit weg: "+weit(e[0])+", eingestellt sind höchstens "+weit(maxAnflug)+" (im Planer änderbar)"); return; }
            String zuViel=freigabe.passt(uhr(),a,ab); if(zuViel==null) zuViel=zaunPasst(a,ab); if(zuViel!=null){ sys(zuViel); return; }
            // Akku immer bis zum ersten Punkt und zurueck rechnen, auch das Steigen: Am 29.12.2026 war er nach dem Steigen auf 109 m leer, ohne einen einzigen Punkt
            double oben=Math.max(hoehe,z.getDouble(kreis?"hoehe_m":"hoehe")), v=e[0]>Flieger.WEIT?Math.max(a.tempo,Flieger.REISE):a.tempo; float[] r=new float[]{e[0]+(float)Math.max(0,entfernung())}; if(a.heim!=null) android.location.Location.distanceBetween(a.heim[0],a.heim[1],z.getDouble("lat"),z.getDouble("lon"),r); int fern=Reserve.fuerAnflug(e[0],v,oben-hoehe,r[0],oben); if(akku<fern){ sys("Akku reicht nicht bis zum ersten Punkt ("+weit(e[0])+" weit, "+Math.round(oben)+" m hoch) und zurück: "+akku+" %, nötig sind "+fern+" %"); return; }
            final boolean video=!a.foto&&missionJson.optBoolean("video"); String film=!video?"":filmt?"\nEs läuft schon eine Aufnahme: Sie bleibt an, die App beendet sie nicht.":(kreis?"\nVideo: Die Aufnahme läuft, bis du STOPP drückst.":"\nVideo: Die Aufnahme läuft vom ersten bis zum letzten Punkt.")+(karteFrei>=0&&karteFrei<1000?"\nAchtung: Auf der SD-Karte ist kaum noch Platz.":"");
            int fotos=!a.foto?0:(a.wp.length-ab)*(!a.schraeg?1:a.senkrecht?5:4); String platz=fotosFrei>=0&&fotos>fotosFrei?"\nAchtung: Es kommen noch "+fotos+" Fotos, auf die SD-Karte passen "+fotosFrei:""; if(video) platz=film;
            frage(ab>0?"Mission fortsetzen?":"Mission starten?",missionInfo+"\n"+(kreis?"Mittelpunkt: ":ab>0?"Weiter ab Punkt "+(ab+1)+": ":"Erster Punkt: ")+weit(e[0])+" entfernt"+(e[0]>Flieger.WEIT?", etwa "+Math.max(1,Math.round(e[0]/v/60))+" min":"")+"\nAkku "+akku+" %, "+sats+" Satelliten"+(!kreis&&endeCode(missionJson.optString("ende","gohome"))==1&&!heimOk?"\nStartpunkt unbekannt: bleibt am letzten Punkt stehen":"")+platz+"\n\n"+(a.poi!=null?"Die App richtet Drohne und Kamera auf den Blickpunkt.":!stellt?"Kamera am Rad eingestellt?":!a.foto?(Double.isNaN(a.ruhe)?"Die App stellt die Kamera an den Punkten mit eigener Neigung.":"Die App hält die Kamera auf "+Plan.neigung(a.ruhe)+"."):"Die App stellt die Kamera: beim Foto "+Plan.neigung(a.neigung)+(a.senkrecht?" und senkrecht":"")+", sonst "+Plan.neigung(a.ruhe)+".")+" Weg frei von Bäumen und Leitungen?"+(e[0]>500?" So weit weg siehst du die Drohne kaum. Die Höhe zählt ab dem Startpunkt, nicht über dem Gelände dort.":"")+"\n"+(knueppelDa()?"Abbrechen: STOPP oder einen Knüppel am Controller bewegen.":"Abbrechen: STOPP. Der Controller meldet seine Knüppel nicht, sie brechen nicht ab!"),"Zum Losfliegen halten",()->missionLos());
        } catch(Exception x){ sys("Mission-Fehler: "+x.getMessage()); }
    }
    void missionLos(){
        if(!scharf||joyStrom||!motoren||flieger.fliegt||sicht.auto()!=null){ sys("Nicht gestartet: Zustand hat sich geändert"); return; }
        final Flieger.Auftrag a; try{ a=auftrag(missionJson); }catch(Exception e){ sys("Mission-Fehler: "+e.getMessage()); return; } String nein=abweisung(); if(nein==null) nein=freigabe.passt(uhr(),a,Flieger.ab(flieger.erreicht,missionZahl())); if(nein==null) nein=zaunPasst(a,a.kreis!=null?0:Flieger.ab(flieger.erreicht,missionZahl())); if(nein!=null){ sys(nein); return; }
        notfall.ende(); serie=false; final int h=halt, n=flieger.nummer(); sys("Übernehme die Steuerung …"); filmPlan=0;
        final boolean video=!a.foto&&missionJson.optBoolean("video")&&!filmt;
        new Thread(()->{ try {
            if(a.foto){ sende(APP,CAM,0x40,0x02,0xe1,new byte[]{KCODE[0]},"Modus Foto"); Thread.sleep(400); }
            else if(video){ sende(APP,CAM,0x40,0x02,0xe1,new byte[]{KCODE[1]},"Modus Video"); ui.post(()->{ kameraModus=1; kamModusMs=uhr(); zeige(); }); Thread.sleep(450); }
            if(holeSteuerung(h)&&scharf&&!joyStrom&&h==halt&&vorn&&flieger.los(n,a)){ ui.post(()->{ if(reiter==3) blattZu(); }); if(video){ filmVon=flieger.erreicht; filmBisEnde=a.kreis!=null; if(a.kreis!=null||a.wp.length-Flieger.ab(filmVon,a.wp.length)<2) filmStart(); else filmPlan=1; }      // nur noch ein Punkt offen: gleich aufnehmen
                sys(!video?"Mission läuft. Abbruch: STOPP":a.kreis!=null?"Mission läuft. Abbruch: STOPP":"Mission läuft. Video ab dem ersten Punkt. Abbruch: STOPP"); Protokoll.i(TAG,"FLIEGER los, "+a.wp.length+" Punkte ab "+flieger.erreicht+", Tempo "+a.tempo+", Knueppelmeldung "+knueppelDa()); }
            else gibZurueck(h);
        } catch(Exception e){ sys("Mission-Fehler: "+e.getMessage()); } },"mission-los").start();
    }

    /** V-Stick: Steuerung an die App holen (03/80 01), auf ctrlDev=APP warten, dann 03/8e streamen. Aus = zurueck an den Controller. */
    private volatile boolean holt=false;
    void vstickAus(String text){ joyStrom=false; zeige();
        new Thread(()->{ int a=sendeMitAck(FC,0x40,0x03,0x80,new byte[]{2},"CLOSE_GS",1500); sys(a==0?text:"V-Stick aus, Rückgabe nicht bestätigt: STOPP drücken"); },"vstick-aus").start(); }
    void vstickToggle(){
        if(joyStrom){ vstickAus("V-Stick aus, Controller steuert"); return; }
        if(!scharf){ sys("Erst SCHARF"); return; }
        if(flieger.fliegt){ sys("Drohne fliegt selbst: erst STOPP"); return; } if(holt) return; String nein=inLuft?abweisung():null; if(nein!=null){ sys(nein); return; } flieger.ende(); holt=true; final int h=halt;
        new Thread(()->{ try {
            if(holeSteuerung(h)&&scharf&&h==halt&&vorn){ notfall.ende(); wache.an(); joyStrom=true; if(h!=halt){ joyStrom=false; return; } zeige(); sys("V-Stick an ("+tempo.name+")"); Protokoll.i(TAG,"VSTICK AN "+tempo.name); }
            else gibZurueck(h);
        } finally { holt=false; } },"vstick-an").start();
    }
    /** App ganz oben und bedienbar? Sonst wird keine Steuerung uebernommen. */ volatile boolean vorn=true;
    @Override protected void onResume(){ super.onResume(); vorn=true; }
    /** Auch ein fremdes Fenster ueber der App (Kopplungshinweis, Assistent, Rueckfrage des Systems) haelt die Automatik an: Der erste Tipp auf STOPP traefe nur dieses Fenster. */
    @Override protected void onPause(){ super.onPause(); vorn=false; flieger.anhalten("Anderes Fenster über der App: angehalten."); }
    /** Steuerung holen und warten, bis die Drohne die App als Steuernden meldet. h = Stand von halt: ein STOPP dazwischen bricht ab. Nicht im UI-Thread. */
    boolean holeSteuerung(int h){
        if(h!=halt||sendeMitAck(FC,0x40,0x03,0x80,new byte[]{1},"OPEN_GS",2000)!=0) return false;
        long t=uhr(); while(ctrlDev!=1&&h==halt&&uhr()-t<2000) try{ Thread.sleep(20); }catch(InterruptedException e){ return false; }
        return ctrlDev==1&&h==halt; }
    /** Uebernahme gescheitert: Steuerung sicher beim Controller lassen. Nach STOPP macht das schon der Notfall-Ablauf. */
    void gibZurueck(int h){ if(h!=halt||joyStrom) return; int a=sendeMitAck(FC,0x40,0x03,0x80,new byte[]{2},"CLOSE_GS",1000); if(h==halt) sys("Nicht gestartet: Steuerung nicht übernommen"+(a==0?"":". Zur Sicherheit STOPP drücken")); }
    /** Landen: erst den Knueppel-Strom stoppen, sonst holt er die Drohne sofort aus dem Landemodus (Log 14:48:51). */
    void landen(){ flieger.ende(); halt++; notfall.ende(); joyStrom=false; zeige(); sende(APP,FC,0x40,0x03,0x2a,new byte[]{0x02},"LANDEN"); sys("Landen. Mit V-Stick kannst du abbrechen"); }
    final Notfall notfall=new Notfall(new Notfall.Drohne(){
        public void sende(int id,int w,String was){ MainActivity.this.sende(APP,FC,0x40,0x03,id,new byte[]{(byte)w},was); }
        public int modus(){ return modus; } public int steuert(){ return ctrlDev; } public boolean motoren(){ return motoren; } public double sinken(){ return vRunter; }
        public long osdMs(){ return osdMs; } public boolean verbunden(){ return linkAuf&&frisch(osdMs); } public long jetzt(){ return uhr(); }
        public void warte(long ms) throws InterruptedException { Thread.sleep(ms); } public void melde(String t){ sys(t); } });
    /** Zaehlt bei STOPP/SOFORT LANDEN hoch: laufender Upload oder Missionsstart sendet danach nichts mehr. */
    volatile int halt=0;
    void stopp(){ flieger.ende(); karteZu(); halt++; scharf=false; joyStrom=false; zeige(); notfall.stopp(); }
    void sofortLanden(){ flieger.ende(); karteZu(); halt++; scharf=false; joyStrom=false; zeige(); notfall.landen(); }

    /** Fuer das IFrame-Anfordern: Stand der Videobytes und wann zuletzt ein IDR angefordert wurde. */
    private volatile long videoBytesAlt = 0, iframeMs = 0;
    /** Video in der Punkte-Mission (seit 5.3): 0 = keins, 1 = wartet auf den ersten Punkt, 2 = Aufnahme von der App gestartet. filmVon = Stand von flieger.erreicht beim Losfliegen. */
    private volatile int filmPlan = 0, filmVon = 0; private volatile long filmSeit = 0; private volatile boolean filmGewarnt = false, filmLief = false, filmBisEnde = false;
    private void filmStart(){ filmPlan=2; filmSeit=uhr(); filmLief=filmGewarnt=false; if(!filmt) sende(APP,CAM,0x40,0x02,0x02,new byte[]{1},"MISSION REC"); sys("Video läuft"); }
    private void filmStopp(){ if(filmt||uhr()-filmSeit<4000){ sende(APP,CAM,0x40,0x02,0x02,new byte[]{0},"MISSION STOP"); sys("Video beendet"); } }
    /** Im Sendetakt: Aufnahme am ersten Punkt starten, am letzten oder beim Ende der Mission beenden. Eine Aufnahme, die der Pilot selbst gestartet hat, fasst die App nie an. */
    private void filmTakt(){ int z=filmPlan; if(z==0) return;
        if(!flieger.fliegt){ filmPlan=0; if(z==2) filmStopp(); return; }
        if(z==1){ if(flieger.erreicht!=filmVon) filmStart(); return; }
        if(filmt) filmLief=true;
        if(!filmBisEnde&&flieger.erreicht>=missionZahl()){ filmPlan=0; filmStopp(); }
        else if(!filmLief&&!filmGewarnt&&uhr()-filmSeit>4000){ filmGewarnt=true; sys("Video startet nicht: bitte von Hand auslösen"); } }
    private volatile boolean senderAn = true;
    /** 20 Hz im festen Raster: Rechenzeit und verspaetetes Aufwachen verschieben den naechsten Schlag nicht. */
    void starteSender() {
        new Thread(() -> {
            long tick = 0, naechst = System.nanoTime(); android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
            while (senderAn) {
                naechst += 50000000L; long rest = naechst - System.nanoTime(); if (rest < -100000000L) { naechst = System.nanoTime(); rest = 0; }      // nach einer Pause nichts nachholen
                if (rest > 0) try { Thread.sleep(rest / 1000000, (int) (rest % 1000000)); } catch (InterruptedException e) { return; }
                tick++;
                try { if (linkAuf) {
                    if (tick % 3 == 0) sendePing();      // ~7 Hz Ping
                    if (tick % 100 == 0) Protokoll.i(TAG,"VIDEO bytes="+teiler.bytes+" bilder="+teiler.bilder+" schluessel="+teiler.schluessel+" typen="+Long.toBinaryString(teiler.typen)+" gezeigt="+livebild.bilder+" verworfen="+livebild.verworfen);
                    if (tick % 40 == 0) sende(APP, FUNKB, 0x40, 0x09, 0x21, null, null);   // Funkkanal abfragen (lesend, wie DJI Fly)
                    if (tick % 100 == 50) sende(APP, CAM, 0x40, 0x02, 0xac, null, "VideoEncode Get");   // DIAG: aktuelles Videoformat (H.264/H.265) abfragen
                    if (tick % 10 == 0) {      // Video kommt an, aber es wird keins gezeigt (z. B. zurueck aus DJI Fly: Schluesselbild schon durch) -> frisches IDR anfordern, hoechstens 1x/s
                        long j = uhr();
                        if (teiler.bytes > videoBytesAlt && j - livebild.letztesMs > 700 && j - iframeMs > 1000) { sende(APP, CAM, 0x40, 0x02, 0xb3, null, "IFrame anfordern"); iframeMs = j; }
                        videoBytesAlt = teiler.bytes;
                    }
                    if (tick % 10 == 0) sendeLink();     // 2 Hz Link-Keepalive
                    if (scharf) { sendeDa(); if (tick % 20 == 0) sendeGps(); }
                    float[] w = flieger.schritt();
                    if (w!=null) sendeFlug(w); else if (joyStrom) { String weg = wache.pruefe(uhr(), osdMs, inLuft, rcWeg?modus|0x80:modus, ctrlDev, knueppelDa()?rcAusschlag:-1, schalterEben(), freigabe.abweisung(uhr(), entfernung())); if (weg==null) sendeJoy(); else { Protokoll.i(TAG,"WACHE "+weg+String.format(java.util.Locale.ROOT," | modus=%d ctrlDev=%d weit=%.1f",modus,ctrlDev,entfernung())); vstickAus(weg); if (toene) ui.post(() -> ton(Warner.ENDE)); } } else if (scharf) sendeNeutral();   // nie beide zugleich
                    filmTakt();
                    if (Rekorder.an()) try { Rekorder.text('S', schrieb(w)); } catch (RuntimeException e) { Rekorder.text('L',"FEHLER Schrieb "+e); }      // immer erst nach dem Senden
                } } catch (RuntimeException e) { Protokoll.e(TAG,"SENDER",e); }        // ein Fehler darf den Takt nie beenden
            }
        }, "sender").start();
    }

    // ---- Empfang --------------------------------------------------------------
    int rxFehler=0;
    void leser(int g, FileInputStream strom4) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        Duml.Strom strom = new Duml.Strom();
        strom.video = (b,o,n) -> { bildMs=uhr(); for (BildTeiler.Bild x : teiler.rein(b,o,n)) { livebild.bild(x); live.bild(x, System.nanoTime()/1000); } };
        strom.sonst = (b,o,n) -> Rekorder.teil('X',b,o,n);
        byte[] buf = new byte[16384];
        try {
            while (g == verbindung) {
                int n = strom4.read(buf);
                if (n < 0 || g != verbindung) break;
                if (n > 0) for (byte[] blk : strom.rein(buf, n)) { if (Rekorder.an()) Rekorder.satz('R', blk);
                    for (Duml.Paket p : Duml.pakete(blk, blk.length)) try { rx(p); } catch (RuntimeException e) { if (rxFehler++ < 20) Protokoll.e(TAG,"RX "+h2(p.set)+"/"+h2(p.id),e); } }
            }
        } catch (Exception e) { Protokoll.i(TAG,"LESER Ende "+e); }
        if (g != verbindung) return;                              // laengst getrennt oder schon neu verbunden
        sys("Verbindung zum Controller verloren"); schliesse(g); verbinde(1);
    }

    /** Nach einem Lesefehler von selbst neu verbinden, solange der Controller noch angesteckt ist. Entsichert wird dabei nie. */
    private void verbinde(int versuch){ if(versuch>5) return; ui.postDelayed(()->{ if(linkAuf||isDestroyed()||usb.getAccessoryList()==null) return; Protokoll.i(TAG,"LESER neu verbinden, Versuch "+versuch); pruefeAccessory(null); if(!linkAuf) verbinde(versuch+1); },800L*versuch); }

    void rx(Duml.Paket p) {
        if (p.set==0x03 && p.id==0x43 && p.daten.length>50) {
            int sw = (p.daten[32]&0xff)|((p.daten[33]&0xff)<<8)|((p.daten[34]&0xff)<<16)|((p.daten[35]&0xff)<<24);
            java.nio.ByteBuffer q = java.nio.ByteBuffer.wrap(p.daten).order(java.nio.ByteOrder.LITTLE_ENDIAN); double lo = Math.toDegrees(q.getDouble(0)), la = Math.toDegrees(q.getDouble(8));
            boolean an = (sw & 0x08)!=0, aus; int alt;
            synchronized (flieger) {                         // ein Satz: der Regler sieht nie halb alte, halb neue Werte
                aus = motoren && !an; alt = ctrlDev; motoren = an; inLuft = an && (sw & 0x04)!=0; int sl = (sw>>>13)&3; if (schalterLage>=0 && sl!=schalterLage) schalterMs = uhr(); schalterLage = sl; modus = p.daten[30]&0x7f; rcWeg = (p.daten[30]&0x80)!=0;   // Bit 7: Drohne hat keinen Kontakt zum Controller
                if (p.daten.length>52) ctrlDev = p.daten[52]&0xff;
                hoehe = i16(p.daten,16)/10.0; startFail = p.daten[38]&0xff; sats = p.daten[36]&0xff; gpsStufe = Math.min(5,(sw>>>18)&15); vRunter = i16(p.daten,22)/10.0;
                lon = lo; lat = la; vNord = i16(p.daten,18)/10.0; vOst = i16(p.daten,20)/10.0; kurs = i16(p.daten,28)/10.0; nick = i16(p.daten,24)/10.0; roll = i16(p.daten,26)/10.0; osdMs = uhr();
            }
            if (inLuft) flog = true;
            if (aus) { flieger.ende(); String warum = motorHalt(p.daten[50]&0xff), sonst = flog?"Gelandet, Controller steuert":"Motoren aus, Controller steuert"; flog = false;
                if (alt==1) { joyStrom=false; zeige(); sende(APP,FC,0x40,0x03,0x80,new byte[]{2},"CLOSE_GS nach Landung"); }        // gelandet: Steuerung nicht bei der App liegen lassen
                if (warum!=null) sys(warum); else if (alt==1) sys(sonst); }
            sicht.telemetrie();
            long jetzt = uhr();
            if (jetzt-lastKursLog > (motoren?250:5000)) { lastKursLog = jetzt;
                Protokoll.i(TAG, String.format(java.util.Locale.ROOT, "KURS %.1f vN=%.1f vO=%.1f hoehe=%.1f motoren=%b", kurs, vNord, vOst, hoehe, motoren)); }
            int aktion = p.daten[37]&0xff;
            if (modus!=lastModus || startFail!=lastFail || sw!=lastStatus || ctrlDev!=lastCtrlDev) {
                lastModus=modus; lastFail=startFail; lastStatus=sw; lastCtrlDev=ctrlDev;
                Protokoll.i(TAG, String.format("OSD modus=%d(%s)%s status=0x%08x motoren=%b aktion=%d startFail=0x%02x abschalt=0x%02x ctrlDev=%d(%s) hoehe=%.1f",
                    modus, modusName(modus), rcWeg?" ohne RC":"", sw, motoren, aktion, startFail, p.daten.length>50?p.daten[50]&0xff:0, ctrlDev, ctrlName(ctrlDev), hoehe));
            }
        }
        if (p.set==0x03 && p.id==0x44 && p.daten.length>=36) {
            long mask = (p.daten[32]&0xffL)|((p.daten[33]&0xffL)<<8)|((p.daten[34]&0xffL)<<16)|((p.daten[35]&0xffL)<<24);
            String gz = freigabe.home(p.daten, uhr()); if (gz!=null) { Protokoll.i(TAG, gz); if (!freigabe.fehlt(uhr())) freiGemeldet=false; else if (!freiGemeldet) { freiGemeldet=true; sys("Drohne nicht freigegeben: nur 30 m hoch und 50 m weit. Oben links antippen"); } }
            boolean sim = (mask & 0x01)!=0;
            if (sim != simModus) { simModus = sim;
                Protokoll.i(TAG, "HOMEPOINT in_simulation_mode=" + sim + " mask=0x" + Long.toHexString(mask));
                }
        }
        if (p.set==0x0d && p.id==0x02 && p.daten.length>26) { akku = p.daten[20]&0xff; spannung = ((p.daten[1]&0xff)|((p.daten[2]&0xff)<<8))/1000f; akkuMs = uhr(); Reserve.messe(akkuMs,akku,motoren&&hoehe>0.5); }
        if (p.set==0x03 && p.id==0x53) { String rz = freigabe.rand(p.daten, uhr()); if (rz!=null) Protokoll.i(TAG, rz+String.format(java.util.Locale.ROOT," weit=%.1f modus=%d", entfernung(), modus)); }
        if (p.set==0x02 && p.id==0xac) Protokoll.i(TAG, "VENC-GET len="+p.daten.length+" d="+Duml.hex(p.daten, p.daten.length));   // DIAG Video Encode Get
        funk(p);
        if (p.set==0x02 && (p.typ&0x80)!=0) synchronized(kSperre){ if(p.seq==kNr){ kAck=p.daten.clone(); kSperre.notifyAll(); } }
        else if (p.set==0x02 && p.id==0x81) kamera.status(p.daten);
        else if (p.set==0x02 && p.id==0x83) { chart=p.daten.clone(); chartMs=uhr(); hilfe.postInvalidate(); }
        if (p.set==0x02 && p.id==0x80 && p.daten.length>13 && p.daten[0]!=kamByte0) { kamByte0=p.daten[0]; Protokoll.i(TAG,"KAMSTAT "+Duml.hex(p.daten,64)); }
        if (p.set==0x02 && p.id==0x80 && p.daten.length>13) { kamera.kurz(p.daten); filmt=kamera.filmt;
            if(!filmt&&!serie&&uhr()-kamModusMs>3000){ int a=kamera.art; for(int i=0;i<KCODE.length;i++) if(KCODE[i]==a&&kameraModus!=i){ kameraModus=i; zeige(); } }   // Modus der Kamera uebernehmen, z. B. nach Neustart der App
            karteFrei=java.nio.ByteBuffer.wrap(p.daten).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(9)&0xffffffffL; if(p.daten.length>=17) fotosFrei=java.nio.ByteBuffer.wrap(p.daten).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(13)&0xffffffffL; }
        if ((p.typ&0x80)!=0 && p.set==0x03) quittung(p);
        if ((p.typ&0x80)!=0) switch (p.set<<8|p.id) { case 0x032a: case 0x010a: case 0x0100: case 0x038e: case 0x0329: case 0x0380: case 0x0382: case 0x0386: case 0x0a96: case 0x0a16: case 0x0a9b:
            String k = h2(p.set) + "/" + h2(p.id);
            logLine("RX", "ANTWORT "+k+" "+name(k)+" d="+Duml.hex(p.daten,8));
            Protokoll.i(TAG, String.format("RX-ANTWORT %s typ=0x%02x src=%02x d=%s",
                k, p.typ, p.src, Duml.hex(p.daten, p.daten.length)));
        }
    }

    /** Funk, Controller-Akku, Laendercode und Startpunkt: nur Anzeige, Felder an eigenen Aufnahmen geprueft. */
    void funk(Duml.Paket p){
        byte[] d=p.daten; long t=uhr(); int k=p.set<<8|p.id;
        if(k==0x0908 && d.length>0){ int v=d[0]&0x7f; if((d[0]&0x80)!=0){ funkAuf=v; funkAufMs=t; } else { funkAb=v; funkAbMs=t; } }
        else if(k==0x0921 && d.length>=7){ kanal=d[3]&0xff; kanalMs=t; }
        else if(k==0x0936 && d.length==4){ float v=java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN).getFloat(); if(v>0.01f&&v<100){ rate=v; rateMs=t; } }
        else if(p.set==6 && k!=0x0605 && k!=0x061e && rcArten.add(p.id)) Protokoll.i(TAG,"CONTROLLER "+h2(p.set)+"/"+h2(p.id)+" d="+Duml.hex(d,20));
        else if(k==0x0605 && d.length>=8){ int g=0; for(int i=0;i<4;i++) g=Math.max(g,Math.abs(((d[2*i]&0xff)|((d[2*i+1]&0xff)<<8))-1024)); rcAusschlag=g/660.0; if(d.length>=10&&Math.abs(((d[8]&0xff)|((d[9]&0xff)<<8))-1024)>40) radMs=t; if(rcKnueppelMs==0) Protokoll.i(TAG,"KNUEPPEL 06/05 kommt an"); rcKnueppelMs=t; }
        else if(k==0x0405 && d.length>=6){ double g=i16(d,0)/10.0; if(Math.abs(g)<=95){ gimbal=g; gimbalMs=t; if(sicht!=null) sicht.kippt(); } }      // nach einem Akkuwechsel kommen kurz unmoegliche Werte bis 175 Grad
        else if(k==0x061e && d.length>=5){ rcAkku=d[4]&0xff; rcAkkuMs=t; }
        else if(k==0x0719 && d.length>=3 && d[1]>='A' && d[1]<='Z' && d[2]>='A' && d[2]<='Z') land=""+(char)d[1]+(char)d[2];
        else if(k==0x0344 && d.length>=22){ java.nio.ByteBuffer q=java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            heimLon=Math.toDegrees(q.getDouble(0)); heimLat=Math.toDegrees(q.getDouble(8)); heimOk=(d[20]&1)!=0 && Math.abs(heimLat)<=90 && Math.abs(heimLon)<=180; }
    }

    // ---- UI -------------------------------------------------------------------
    static final int ROT=0xffe0303a, BLAU=0xff1f7ae0, KARTE=0xf214181d, FELD=0x1fffffff;
    static final int VOLL=ViewGroup.LayoutParams.MATCH_PARENT, KNAPP=ViewGroup.LayoutParams.WRAP_CONTENT;
    View baueUI() {
        android.widget.FrameLayout w = new android.widget.FrameLayout(this); wurzel=w; w.setBackgroundColor(0xff000000);
        android.view.SurfaceView sv = new android.view.SurfaceView(this);
        sv.getHolder().addCallback(new android.view.SurfaceHolder.Callback(){
            public void surfaceCreated(android.view.SurfaceHolder x){ livebild.start(x.getSurface()); }
            public void surfaceChanged(android.view.SurfaceHolder x,int f,int c,int d){}
            public void surfaceDestroyed(android.view.SurfaceHolder x){ livebild.stopp(); } });
        bildFlaeche=sv; w.addView(sv); w.addView(hilfe=new Hilfslinien(this),new android.widget.FrameLayout.LayoutParams(VOLL,VOLL)); w.addView(rahmen=new Rahmen(this)); w.addView(waage=new Wasserwaage(this));
        int k=dp(300);
        w.addView(padL=new StickView(this,true), platz(k,k,Gravity.BOTTOM|Gravity.LEFT,dp(12),0,0,dp(12)));
        w.addView(padR=new StickView(this,false), platz(k,k,Gravity.BOTTOM|Gravity.RIGHT,0,0,dp(12),dp(12)));
        padL.setVisibility(View.GONE); padR.setVisibility(View.GONE);
        w.addView(daten=new Anzeige(this,Anzeige.DATEN)); if(flach()){ w.addView(kInfo=new Anzeige(this,Anzeige.KAMERA)); Sprache.sag(kInfo,"Kameraeinstellungen"); kInfo.setVisibility(View.GONE); kInfo.setOnClickListener(v -> blattAuf(1)); }

        kopf = new LinearLayout(this); kopf.setGravity(Gravity.CENTER_VERTICAL); if(!flach()) kopf.setBackgroundColor(0x8c000000);
        kopf.addView(leiste=new Anzeige(this,Anzeige.LEISTE), new LinearLayout.LayoutParams(0,VOLL,1)); leiste.setOnClickListener(v -> blattAuf(0));
        View mehr=new RundKnopf(this,Symbol.MEHR,"",v -> { if(reiter>=0) blattZu(); else blattAuf(0); }); ((RundKnopf)mehr).setze(Symbol.MEHR,"",0,0xffffffff); Sprache.sag(mehr,"Einstellungen");
        kopf.addView(mehr, new LinearLayout.LayoutParams(dp(56),VOLL));
        w.addView(kopf, platz(VOLL,dp(48),Gravity.TOP,0,0,0,0));

        links = new LinearLayout(this); links.setOrientation(LinearLayout.VERTICAL);
        kScharf=rund(links,Symbol.ZU,"Gesichert",v -> { if(scharf&&joyStrom){ sys("Erst V-Stick ausschalten"); return; } if(flieger.fliegt){ sys("Drohne fliegt selbst: erst STOPP"); return; } if(!linkAuf){ sys("Kein Controller verbunden"); return; } scharf=!scharf; zeige(); });
        kFlug=rund(links,Symbol.START,"Start",v -> { if(motoren) landen(); else startFrage(); });
        kVStick=rund(links,Symbol.STICK,"V-Stick",v -> vstickToggle());
        kMission=rund(links,Symbol.ROUTE,"Mission",v -> { if(reiter==3) blattZu(); else blattAuf(3); });
        kFolgen=rund(links,Symbol.FOLGEN,"Folgen",v -> { if(reiter>=Folgen.AB) blattZu(); else if(!sicht.an){ if(joyStrom){ sys("Erst V-Stick ausschalten"); return; } blattZu(); sicht.schalte(true); zeige(); } else blattAuf(Folgen.AB); });
        w.addView(links);

        rechts = new LinearLayout(this); rechts.setOrientation(LinearLayout.VERTICAL); rechts.setGravity(Gravity.CENTER_HORIZONTAL);
        kKamera=rund(rechts,Symbol.FOTO,"Foto",v -> { kameraWahl.setVisibility(kameraWahl.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE); if(reiter>=0) blattZu(); });
        ausloeser=new Ausloeser(this,v -> ausloesen()); ausloeser.setOnLongClickListener(v -> { if(!linkAuf) return false; sende(APP,CAM,0x40,0x02,0x02,new byte[]{0x00},"STOP"); sys("Aufnahme-Stopp gesendet"); return true; }); LinearLayout.LayoutParams al=new LinearLayout.LayoutParams(dp(78),dp(78)); al.topMargin=dp(6); rechts.addView(ausloeser,al);
        kameraText=text(12,0xffffffff); kameraText.setShadowLayer(dp(3),0,0,0xcc000000); kameraText.setGravity(Gravity.CENTER); LinearLayout.LayoutParams kl=new LinearLayout.LayoutParams(dp(96),KNAPP); kl.topMargin=dp(8); rechts.addView(kameraText,kl);
        kMess=rund(rechts,Symbol.MESSEN,"Messen",v -> messen()); ((LinearLayout.LayoutParams)kMess.getLayoutParams()).topMargin=dp(6);
        w.addView(rechts);
        kameraWahl = new LinearLayout(this); kameraWahl.setBackground(flaeche(KARTE,16)); kameraWahl.setPadding(dp(8),dp(10),dp(8),dp(4)); kameraWahl.setVisibility(View.GONE);
        for(int i=0;i<3;i++){ final int n=i; rund(kameraWahl,KSYM[i],KNAME[i],v -> kameraSetze(n)); }
        w.addView(kameraWahl);

        if(flach()) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);      // hochkant ist das Handy zu schmal
        minikarte = new Minikarte(this); minikarte.setVisibility(View.GONE); w.addView(minikarte);
        planer = new Planer(this); w.addView(planer.sicht);
        notReihe = new LinearLayout(this);
        LinearLayout.LayoutParams n1=new LinearLayout.LayoutParams(dp(150),dp(50)), n2=new LinearLayout.LayoutParams(dp(190),dp(50)); n2.leftMargin=dp(12);
        Button b1=knopf("STOPP",ROT,v -> stopp()), b2=knopf("SOFORT LANDEN",0xcc5c1218,v -> sofortLanden()); farbe(b1,ROT,25); farbe(b2,0xcc5c1218,25); Sprache.groesse(b1,16);
        notReihe.addView(b1,n1); notReihe.addView(b2,n2); w.addView(notReihe);

        meldung = text(14,0xffffffff); meldung.setPadding(dp(18),dp(9),dp(18),dp(9)); meldung.setBackground(flaeche(0xd914181d,20)); meldung.setAlpha(0); meldung.setGravity(Gravity.CENTER);
        w.addView(meldung); folgen=new Folgen(this); w.addView(folgen.leiste);

        blatt = new LinearLayout(this); blatt.setOrientation(LinearLayout.VERTICAL); blatt.setBackgroundColor(KARTE); blatt.setVisibility(View.GONE); blatt.setClickable(true);
        blattReiter = new LinearLayout(this); blattReiter.setPadding(dp(8),dp(6),dp(8),0); blatt.addView(blattReiter, new LinearLayout.LayoutParams(VOLL,dp(50)));
        ScrollView bs=new ScrollView(this); blattInhalt=new LinearLayout(this); blattInhalt.setOrientation(LinearLayout.VERTICAL); blattInhalt.setPadding(dp(20),dp(8),dp(20),dp(20)); bs.addView(blattInhalt); blatt.addView(bs, new LinearLayout.LayoutParams(VOLL,0,1));
        w.addView(blatt);

        log = text(10,0xff9fe0b4); log.setTypeface(android.graphics.Typeface.MONOSPACE); log.setPadding(dp(10),dp(8),dp(10),dp(8));
        logScroll = new ScrollView(this); logScroll.setBackground(flaeche(0xe6080b0f,12)); logScroll.addView(log); logScroll.setVisibility(View.GONE); w.addView(logScroll);
        karte = new LinearLayout(this); karte.setOrientation(LinearLayout.VERTICAL); karte.setBackground(flaeche(KARTE,20)); karte.setPadding(dp(24),dp(20),dp(24),dp(20)); karte.setVisibility(View.GONE); karte.setClickable(true); w.addView(karte);
        if(flach()&&android.os.Build.VERSION.SDK_INT>=28) w.setOnApplyWindowInsetsListener((v,in)->{ android.view.DisplayCutout dc=in.getDisplayCutout(); int l=dc==null?0:dc.getSafeInsetLeft(), r=dc==null?0:dc.getSafeInsetRight(); if(l!=lochL||r!=lochR){ lochL=l; lochR=r; lage(); } return in; });
        lage();
        return w;
    }
    static final int[] KSYM={Symbol.FOTO,Symbol.VIDEO,Symbol.REIHE}; static final String[] KNAME={"Foto","Video","Reihe"}; static final byte[] KCODE={0x05,0x01,0x04};
    RundKnopf rund(LinearLayout in,int sym,String t,View.OnClickListener l){ RundKnopf b=new RundKnopf(this,sym,t,l); in.addView(b,new LinearLayout.LayoutParams(dp(78),dp(78))); return b; }

    /** Anordnung fuer Hoch-/Querformat und mit/ohne Bildschirmknueppel. STOPP und SOFORT LANDEN bleiben immer frei. */
    void lage() {
        boolean hoch = getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT, st=stickSicht;
        android.util.DisplayMetrics m = new android.util.DisplayMetrics(); getWindowManager().getDefaultDisplay().getRealMetrics(m);
        int vb=Math.min(m.widthPixels,m.heightPixels*16/9); bildFlaeche.setLayoutParams(platz(vb,vb*9/16,Gravity.CENTER,0,0,0,0)); rahmen.setLayoutParams(platz(vb,vb*9/16,Gravity.CENTER,0,0,0,0)); if(waage!=null) waage.setLayoutParams(platz(vb,vb*9/16,Gravity.CENTER,0,0,0,0));
        int not=hoch&&st?328:18, MU=Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL;
        notReihe.setLayoutParams(platz(KNAPP,KNAPP,MU,0,0,0,dp(not)));
        daten.setLayoutParams(st||hoch?platz(dp(350),dp(112),MU,0,0,0,dp(not+64)):platz(dp(350),dp(112),Gravity.BOTTOM|Gravity.LEFT,dp(18),0,0,dp(18)));
        links.setLayoutParams(platz(KNAPP,KNAPP,(hoch?Gravity.CENTER_VERTICAL:Gravity.TOP)|Gravity.LEFT,dp(10),hoch?0:dp(100),0,0));
        rechts.setLayoutParams(platz(dp(104),KNAPP,(hoch?Gravity.CENTER_VERTICAL:Gravity.TOP)|Gravity.RIGHT,0,hoch?0:dp(st?120:230),dp(10),0));
        kameraWahl.setLayoutParams(platz(KNAPP,KNAPP,(hoch?Gravity.CENTER_VERTICAL:Gravity.TOP)|Gravity.RIGHT,0,hoch?0:dp(st?112:222),dp(120),hoch?dp(80):0));
        meldung.setLayoutParams(platz(KNAPP,KNAPP,Gravity.TOP|Gravity.CENTER_HORIZONTAL,dp(20),dp(62),dp(20),0));
        blatt.setLayoutParams(platz(dp(420),VOLL,Gravity.RIGHT,0,dp(48),0,hoch?dp(not+296):0));
        logScroll.setLayoutParams(platz(VOLL,dp(280),Gravity.TOP,dp(hoch?100:110),dp(110),dp(hoch?20:440),0));
        if(!hoch&&flach()) masse(); planer.lage(hoch); folgen.leiste.setLayoutParams(platz(dp(360),KNAPP,MU,0,0,0,dp(hoch?not+64+122:not+62)));
        for(int i=0;i<links.getChildCount();i++){ LinearLayout.LayoutParams q=(LinearLayout.LayoutParams)links.getChildAt(i).getLayoutParams(); q.height=dp(78); links.getChildAt(i).setLayoutParams(q); }
        karte.setLayoutParams(platz(dp(440),KNAPP,Gravity.CENTER,0,0,0,dp(30)));
        if(!hoch&&flach()){ lageHandy(st); return; }
        if(minikarte!=null){ if(minikarte.gross){ int bw=Math.min(m.widthPixels-dp(32),dp(560)), bh=Math.min(m.heightPixels-dp(120),dp(400)); minikarte.setLayoutParams(platz(bw,bh,Gravity.BOTTOM|Gravity.LEFT,dp(16),0,0,dp(16))); }
            else { int side=dp(118); android.widget.FrameLayout.LayoutParams dp0=(android.widget.FrameLayout.LayoutParams)daten.getLayoutParams(); int g=dp0.gravity;
                if((g&Gravity.LEFT)==Gravity.LEFT) minikarte.setLayoutParams(platz(side,side,g,dp0.leftMargin,dp0.topMargin,dp0.rightMargin,dp0.bottomMargin));
                else { boolean top=(g&Gravity.TOP)==Gravity.TOP; int left=Math.max(dp(10),(m.widthPixels-dp(350))/2); minikarte.setLayoutParams(platz(side,side,(top?Gravity.TOP:Gravity.BOTTOM)|Gravity.LEFT,left,top?dp0.topMargin:0,0,top?0:dp0.bottomMargin)); } } }
    }
    /** Handy quer (unter 560 dp hoch). */
    boolean flach(){ android.util.DisplayMetrics m=new android.util.DisplayMetrics(); getWindowManager().getDefaultDisplay().getRealMetrics(m); return Math.min(m.widthPixels,m.heightPixels)<dp(560); }

    // ---- Handy quer, angelehnt an DJI Fly ----
    // Alle Knoepfe stehen in den schwarzen Balken neben dem Bild, Flugdaten klein unten links neben der Karte, Kamerawerte unten rechts.
    // STOPP und SOFORT LANDEN liegen in jedem Zustand an derselben Stelle zwischen Flugdaten und Blatt, nichts verdeckt sie.
    static final int KOPF_H=40, NOT_B=124, NOT_H=96;
    /** Tiefe des Kameralochs links und rechts in Bildpunkten. */ int lochL=0, lochR=0;
    /** In dp: Schirm, Mitte der Knopfspalten vom Rand, freies Bild ab links und bis rechts, linke Kante von STOPP, Breite des Blatts. */ int hB, hH, hSpalte, hLinks, hRechts, hNot, hSeite; /** Zu schmal fuer alles nebeneinander: Flugdaten ueber STOPP. */ boolean hEng;
    private void masse(){ android.util.DisplayMetrics m=new android.util.DisplayMetrics(); getWindowManager().getDefaultDisplay().getRealMetrics(m); hB=(int)(m.widthPixels/m.density); hH=(int)(m.heightPixels/m.density);
        hSpalte=Math.max(46,(int)Math.ceil(Math.max(lochL,lochR)/m.density)+28); hLinks=hSpalte+38; hRechts=hSpalte+42; hEng=hB-(hLinks+258+NOT_B+8)<300; hNot=hEng?hLinks:hLinks+258; hSeite=Math.min(420,hEng?hB-hLinks-262:hB-hNot-NOT_B-8); }
    void zelle(View v,int b,int h,int oben){ LinearLayout.LayoutParams q=(LinearLayout.LayoutParams)v.getLayoutParams(); q.width=dp(b); q.height=dp(h); q.topMargin=dp(oben); q.leftMargin=0; q.weight=0; v.setLayoutParams(q); }
    private void lageHandy(boolean st){
        final int BL=Gravity.BOTTOM|Gravity.LEFT, BR=Gravity.BOTTOM|Gravity.RIGHT, TL=Gravity.TOP|Gravity.LEFT, TR=Gravity.TOP|Gravity.RIGHT; int l=hLinks, r=hRechts, k=Math.min(200,(hB-l-r-NOT_B-24)/2), z=Math.min(64,(hH-KOPF_H-10)/5), neben=hNot+NOT_B+8, ueber=10+NOT_H+8, tief=hEng&&!st?ueber:10;
        boolean zu=reiter>=0||planer.offen()||karte.getVisibility()==View.VISIBLE; int bis=zu?hB-hSeite-8:hB-r;       // so weit reicht das freie Bild nach rechts
        kopf.setLayoutParams(platz(VOLL,dp(KOPF_H),Gravity.TOP,0,0,0,0)); if(planer.offen()) kopf.setBackgroundColor(0xff14181d); else kopf.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xb3000000,0x59000000,0})); rechts.setVisibility(zu?View.INVISIBLE:View.VISIBLE); padL.setLayoutParams(platz(dp(k),dp(k),BL,dp(l),0,0,dp(10))); padR.setLayoutParams(platz(dp(k),dp(k),BR,0,0,dp(r),dp(10)));
        notReihe.setOrientation(LinearLayout.VERTICAL); Button n1=(Button)notReihe.getChildAt(0), n2=(Button)notReihe.getChildAt(1); zelle(n1,NOT_B,46,0); zelle(n2,NOT_B,40,10); Sprache.groesse(n2,12.5f); n2.setPadding(0,0,0,0); notReihe.setLayoutParams(platz(KNAPP,KNAPP,BL,dp(st&&hEng?l+k+12:hNot),0,0,dp(10)));
        daten.setLayoutParams(st?platz(dp(254),dp(72),TL,dp(l),dp(KOPF_H+8),0,0):platz(dp(254),dp(72),BL,dp(l),0,0,dp(tief))); kInfo.setLayoutParams(platz(dp(hB-r-neben),dp(44),BR,0,0,dp(r),dp(10)));
        if(minikarte.gross) minikarte.setLayoutParams(platz(dp(Math.min(480,hB-l-r-214)),dp(hH-KOPF_H-6-ueber-(hEng?80:0)),TL,dp(l),dp(KOPF_H+6),0,0)); else minikarte.setLayoutParams(platz(dp(72),dp(72),BL,dp(l),0,0,dp(tief)));
        links.setLayoutParams(platz(KNAPP,KNAPP,TL,dp(hSpalte-37),dp(KOPF_H+(hH-KOPF_H-5*z)/2),0,0)); for(int i=0;i<links.getChildCount();i++) zelle(links.getChildAt(i),74,z,0);
        rechts.setLayoutParams(platz(dp(84),KNAPP,TR,0,dp(hH/2-96),dp(hSpalte-42),0)); zelle(kKamera,62,62,0); zelle(ausloeser,62,62,3); zelle(kameraText,84,18,2); kameraText.setSingleLine(true); zelle(kMess,62,62,3);
        kameraWahl.setLayoutParams(platz(KNAPP,KNAPP,TR,0,dp(Math.max(hH/2-106,KOPF_H+46)),dp(r+4),0)); for(int i=0;i<kameraWahl.getChildCount();i++) zelle(kameraWahl.getChildAt(i),62,62,0);
        int ab=st?hEng?l:l+258:l; meldung.setTextSize(13); meldung.setPadding(dp(14),dp(7),dp(14),dp(7)); meldung.setMaxWidth(dp(bis-ab)); meldung.setLayoutParams(st?platz(KNAPP,KNAPP,TL,dp(ab),dp(KOPF_H+8+(hEng?80:0)),0,0):platz(KNAPP,KNAPP,Gravity.TOP|Gravity.CENTER_HORIZONTAL,0,dp(KOPF_H+8),dp((hB-bis-ab)/2),0));
        blatt.setPadding(0,0,lochR,0); blatt.setLayoutParams(platz(dp(hSeite),VOLL,Gravity.RIGHT,0,dp(KOPF_H),0,0)); karte.setPadding(dp(18),dp(14),dp(18),dp(14)); karte.setLayoutParams(platz(dp(hSeite-12)-lochR,KNAPP,Gravity.RIGHT|Gravity.CENTER_VERTICAL,0,dp(KOPF_H/2+16),dp(6)+lochR,dp(16)));       // mittig zwischen Kopfleiste und Rand, 6 dp Luft
        logScroll.setLayoutParams(platz(VOLL,dp(200),Gravity.TOP,dp(l),dp(KOPF_H+8),dp(r),0)); hilfe.ort(st?l+258:l,KOPF_H+(st?56:8)); waage.skala=st?0.17f:0.28f;
        folgen.leiste.setLayoutParams(reiter>=0?platz(dp(Math.min(340,bis-l)),KNAPP,BL,dp(l),0,0,dp(ueber+(hEng?80:0))):platz(dp(Math.min(360,hB-r-neben)),KNAPP,BL,dp(neben),0,0,dp(10)));
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); padL.los(); padR.los(); lage(); int vor=Sprache.nr; Sprache.lade(this); if(vor!=Sprache.nr) neuBeschriften(); }
    /** Andere Anzeigesprache, ohne Neustart: Die Verbindung zum Controller bleibt stehen. -1 = wie am Geraet. */
    void sprache(int n){ Sprache.merke(this,n); neuBeschriften(); }
    private void neuBeschriften(){ ttsSprache(); Sprache.neu(wurzel); if(reiter>=0) blattAuf(reiter); if(linkAuf) try{ startForegroundService(new Intent(this, Dienst.class)); }catch(RuntimeException e){} zeige(); }

    // ---- Rueckfrage mit Halte-Knopf ----
    void frage(String titel,String inhalt,String halten,Runnable tat){
        karte.removeAllViews(); TextView a=text(20,0xffffffff); a.setTypeface(Schrift.FETT); Sprache.setze(a,titel); karte.addView(a);
        TextView b=text(flach()?13:15,0xffc8d0d8); Sprache.setze(b,inhalt); b.setLineSpacing(dp(3),1); b.setPadding(0,dp(flach()?6:10),0,dp(flach()?12:18));
        ScrollView s=new ScrollView(this); s.setScrollbarFadingEnabled(false); s.setVerticalFadingEdgeEnabled(true); s.addView(b); karte.addView(s,new LinearLayout.LayoutParams(VOLL,KNAPP,1));        // was nicht auf den Schirm passt, laesst sich schieben; die Knoepfe bleiben sichtbar
        LinearLayout z=new LinearLayout(this); Button ab=knopf("Abbrechen",FELD,v -> karteZu()); farbe(ab,FELD,24); z.addView(ab,new LinearLayout.LayoutParams(dp(flach()?104:130),dp(48)));
        LinearLayout.LayoutParams hl=new LinearLayout.LayoutParams(0,dp(48),1); hl.leftMargin=dp(12); z.addView(new HaltKnopf(this,halten,BLAU,()->{ if(karte.getVisibility()==View.VISIBLE){ karteZu(); tat.run(); } }),hl); karte.addView(z); karte.setVisibility(View.VISIBLE); if(flach()){ minikarte.setzeGross(false); lage(); } }
    void karteZu(){ boolean war=karte.getVisibility()==View.VISIBLE; karte.setVisibility(View.GONE); karte.removeAllViews(); if(war&&flach()) lage(); }
    /** Bergmodus: einschalten nur ueber die Rueckfrage, ausschalten sofort. */
    void bergSchalter(boolean an){
        if(flieger.fliegt){ sys("Erst den automatischen Flug anhalten"); blattAuf(0); return; }
        if(!an){ berg=false; Flieger.deckel=Flieger.HOCH_MAX; Protokoll.i(TAG,"BERGMODUS aus"); sys("Bergmodus aus"); zeige(); blattAuf(0); return; }
        blattAuf(0); new Thread(()->{ int g=linkAuf&&frisch(osdMs)?liesDrohneMax():-1; if(g>0) drohneMax=g; ui.post(this::bergFrage); },"berg").start(); }
    private void bergFrage(){ int g=drohneMax;
        frage("Bergmodus wirklich anmachen?","Die Drohne kann damit über 120 m über Grund steigen. Gewissenhaft verwenden: Erlaubt sind 120 m über dem Boden unter der Drohne. Die App kennt nur die Höhe ab Startpunkt.\n\n"
            +(g>0&&g<Flieger.BERG_MAX?"In der Drohne sind "+g+" m ab Startpunkt eingestellt. Höher steigt sie nicht, bis du das in DJI Fly änderst.\n\n":"")+"Automatisch geht im Bergmodus nur der Rückweg.","Ich übernehme die Verantwortung",()->{ if(flieger.fliegt){ sys("Erst den automatischen Flug anhalten"); return; }
            berg=true; hochGewarnt=false; Flieger.deckel=Flieger.BERG_MAX; Protokoll.i(TAG,"BERGMODUS an, Verantwortung vom Piloten bestaetigt, Grenze der Drohne "+drohneMax); sys("Bergmodus an: Höhe über Grund selbst im Blick behalten"); zeige(); if(reiter==0) blattAuf(0); }); }
    void schalter(String n,boolean an,java.util.function.Consumer<Boolean> los){ LinearLayout z=new LinearLayout(this); z.setGravity(Gravity.CENTER_VERTICAL); TextView a=text(15,0xffffffff); Sprache.setze(a,n); android.widget.Switch s=new android.widget.Switch(this); Sprache.sag(s,n); s.setChecked(an); s.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffffffff)); s.setTrackTintList(android.content.res.ColorStateList.valueOf(an?BLAU:0x80ffffff)); s.setOnCheckedChangeListener((v,x)->los.accept(x));
        z.addView(a,new LinearLayout.LayoutParams(0,KNAPP,1)); z.addView(s); blattInhalt.addView(z,new LinearLayout.LayoutParams(VOLL,dp(48))); }
    void startFrage(){
        if(!linkAuf){ sys("Kein Controller verbunden"); return; }
        if(!scharf){ sys("Erst entsichern: Schloss antippen"); return; } if(motoren){ sys("Motoren laufen schon"); return; }
        frage("Automatischer Start","Die Motoren starten, die Drohne hebt ab und schwebt in rund 1 m Höhe.\n\nAbstand halten. Propeller frei?"+(gesperrt()?"\n\n"+Freigabe.WAS+"höchstens 30 m hoch und 50 m weit. V-Stick, Folgen und Mission gehen nur bis 20 m um den Startpunkt. Vorher in DJI Fly freigeben hebt das auf.":""),"Zum Starten halten",()->{ if(!scharf||motoren||!linkAuf){ sys("Nicht gestartet: Zustand hat sich geändert"); return; }
            notfall.ende(); sende(APP,FC,0x40,0x03,0x2a,new byte[]{0x01},"ARM/START"); }); }

    // ---- Kamera ----
    private int kNr=-1; private byte[] kAck; private final Object kSperre=new Object(); volatile byte[] chart; volatile long chartMs=0; Hilfslinien hilfe; volatile int takt_s=0; volatile boolean serie=false; volatile int serieZahl=0; boolean zieht=false;
    final java.util.concurrent.ExecutorService kamThread=java.util.concurrent.Executors.newSingleThreadExecutor();
    final Kamera kamera=new Kamera(new Kamera.Draht(){
        public byte[] frage(int id,byte[] d,String was,int ms){ final int nr=nummer(); synchronized(kSperre){ kNr=nr; kAck=null; } sendeNr(nr,APP,CAM,0x40,0x02,id,d,was); long ende=uhr()+ms, r; try { synchronized(kSperre){ while(kAck==null&&(r=ende-uhr())>0) kSperre.wait(r); kNr=-1; return kAck; } } catch(InterruptedException e){ return null; } }
        public long jetzt(){ return uhr(); } public void warte(long ms){ try{ Thread.sleep(ms); }catch(InterruptedException e){} } });
    /** Einstellung im Hintergrund setzen; das Blatt zeigt danach, was die Kamera wirklich meldet. */
    void kam(String was,java.util.function.Supplier<String> tat){ if(!linkAuf||!kamera.da()){ sys("Keine Kamera verbunden"); blattNeu(); return; }
        kamThread.execute(()->{ String f=tat.get(); Protokoll.i(TAG,"KAMERA "+was+": "+(f==null?"ok":f)); if(f!=null) sys(was+": "+f); ui.post(this::blattNeu); }); }
    void blattNeu(){ if(reiter!=1||zieht) return; ScrollView s=(ScrollView)blattInhalt.getParent(); int y=s.getScrollY(); blattAuf(1); s.post(()->s.scrollTo(0,y)); }
    void regler(String n,String[] w,int an,java.util.function.IntConsumer los){ LinearLayout z=new LinearLayout(this); z.setPadding(0,dp(10),0,0); TextView a=text(14,0xffffffff), b=text(14,0xffffffff); Sprache.setze(a,n); b.setGravity(Gravity.RIGHT); Sprache.setze(b,w[an]); z.addView(a); z.addView(b,new LinearLayout.LayoutParams(0,KNAPP,1)); blattInhalt.addView(z);
        android.widget.SeekBar s=new android.widget.SeekBar(this); s.setMax(w.length-1); s.setProgress(an); Sprache.sag(s,n); s.setProgressTintList(android.content.res.ColorStateList.valueOf(BLAU)); s.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffffffff)); s.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x80ffffff));
        s.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){ public void onProgressChanged(android.widget.SeekBar q,int i,boolean u){ Sprache.setze(b,w[i]); } public void onStartTrackingTouch(android.widget.SeekBar q){ zieht=true; } public void onStopTrackingTouch(android.widget.SeekBar q){ zieht=false; los.accept(q.getProgress()); } });
        blattInhalt.addView(s,new LinearLayout.LayoutParams(VOLL,dp(36))); }
    static final int[] TAKTE={0,3,5,10,30};
    void kameraBlatt(){ final Kamera k=kamera; titel("Aufnahme"); wahl(KNAME,kameraModus,i -> { kameraSetze(i); blattAuf(1); }); if(kameraModus==2) hinweis("Mehrere Fotos mit unterschiedlicher Helligkeit.");
        if(kameraModus==0){ int t=0; String[] n=new String[TAKTE.length]; for(int i=0;i<n.length;i++){ n[i]=TAKTE[i]==0?"Einzeln":TAKTE[i]+" s"; if(TAKTE[i]==takt_s) t=i; } titel("Serie, ein Foto alle"); wahl(n,t,i -> { if(serie) sys("Erst die Serie stoppen"); else takt_s=TAKTE[i]; blattAuf(1); }); }
        if(!k.da()) hinweis("Belichtung, Format und Farbe erscheinen, sobald die Kamera verbunden ist.");
        else { final int m=k.modus(); titel("Belichtung"); int mi=m==Kamera.MANUELL?2:m==Kamera.ZEIT?1:0; wahl(new String[]{"Auto","Zeit","Manuell"},mi,i -> kam("Belichtung",()->k.setzeModus(new int[]{1,2,4}[i])));
            if(mi==2){ String[] w=new String[Kamera.ISO.length]; for(int i=0;i<w.length;i++) w[i]=""+Kamera.ISO[i]; regler("ISO",w,k.isoWahl(),i -> kam("ISO",()->k.setzeIso(i))); }
            if(mi>0) regler("Belichtungszeit",Kamera.ZEITEN,k.zeitWahl(),i -> kam("Belichtungszeit",()->k.setzeZeit(i)));
            if(mi<2){ String[] w=new String[19]; for(int i=0;i<19;i++) w[i]=Kamera.evText(i-9); regler("Helligkeit (EV)",w,Math.max(0,Math.min(18,k.ev()+9)),i -> kam("Helligkeit",()->k.setzeEv(i-9))); aktion(k.aeSperre()?"Belichtung gesperrt, lösen":"Belichtung sperren",k.aeSperre()?BLAU:FELD,v -> kam("Belichtungssperre",()->k.setzeSperre(!k.aeSperre()))); }
            wert("Gemessen",()->k.da()?"ISO "+k.isoReal()+", "+k.zeitReal()+" s, f/2,8":"–");
            titel("Foto"); wahl(new String[]{"JPEG","RAW","RAW+JPEG"},k.format()==Kamera.RAW?1:k.format()==Kamera.RAW_JPEG?2:k.format()==1?0:-1,i -> kam("Fotoformat",()->filmt?"erst die Aufnahme stoppen":k.setzeFormat(new int[]{1,0,2}[i]))); abstand(); wahl(new String[]{"4:3","16:9"},k.verhaeltnis(),i -> kam("Seitenverhältnis",()->filmt?"erst die Aufnahme stoppen":k.setzeVerhaeltnis(i)));
            titel("Video"); final int au=k.aufl(), ra=k.rate(); wahl(Kamera.AUFL,au,i -> { int r=ra<0?2:i==0?Math.min(2,ra):ra; kam("Videoformat",()->filmt?"erst die Aufnahme stoppen":k.setzeVideo(i,r)); }); abstand();
            int z=au==0?3:6; String[] rw=new String[z]; for(int i=0;i<z;i++) rw[i]=""+Kamera.RATE[i]; wahl(rw,ra,i -> kam("Bildrate",()->filmt?"erst die Aufnahme stoppen":k.setzeVideo(Math.max(0,au),i))); hinweis("Bilder je Sekunde. 4K geht bis 30.");
            titel("Weißabgleich"); wahl(new String[]{"Auto","Manuell"},k.wbAuto()?0:1,i -> kam("Weißabgleich",()->k.setzeWeiss(i==0,rund(k.kelvin())))); if(!k.wbAuto()){ String[] w=new String[81]; for(int i=0;i<81;i++) w[i]=(2000+100*i)+" K"; regler("Farbtemperatur",w,(rund(k.kelvin())-2000)/100,i -> kam("Farbtemperatur",()->k.setzeWeiss(false,2000+100*i))); }
            titel("Bildstil"); String[] sn={"Schärfe","Kontrast","Sättigung"}, sw={"−3","−2","−1","0","+1","+2","+3"}; for(int i=0;i<3;i++){ final int j=i; regler(sn[i],sw,Math.max(0,Math.min(6,k.stil(i)+3)),v -> kam(sn[j],()->k.setzeStil(j,v-3))); }
            titel("Anti-Flimmer"); wahl(new String[]{"Auto","60 Hz","50 Hz","Aus"},k.flimmer(),i -> kam("Anti-Flimmer",()->k.setzeFlimmer(i))); }
        titel("Kamera neigen"); wahl(new String[]{"Geradeaus","45°","Nach unten"},-1,i -> neige(new double[]{0,-45,-90}[i])); wert("Neigung",()->uhr()-gimbalMs<2000?Math.round(gimbal)+"°":"–");
        titel("Hilfen im Bild"); wahl(new String[]{"Ohne Raster","Drittel"},hilfe.raster?1:0,i -> { hilfe.raster=i==1; hilfe.invalidate(); blattAuf(1); }); abstand(); wahl(new String[]{"Ohne Histogramm","Histogramm"},hilfe.histo?1:0,i -> { hilfe.histo=i==1; hilfe.invalidate(); if(linkAuf) sende(APP,CAM,0x40,0x02,0x60,new byte[]{(byte)i},"Histogramm"); blattAuf(1); });
        titel("Speicher"); wert("SD-Karte frei",()->karteFrei>0?String.format(java.util.Locale.GERMANY,"%.1f GB",karteFrei/1000.0)+(fotosFrei>=0?", "+fotosFrei+" Fotos":""):"–"); wert("Aufnahme",()->filmt?"läuft":"aus"); wert("Livebild",()->uhr()-livebild.letztesMs<2000?"1280 × 720":"kein Bild"); }
    static int rund(int k){ return Math.max(2000,Math.min(10000,k)); }
    void abstand(){ blattInhalt.addView(new View(this),new LinearLayout.LayoutParams(VOLL,dp(8))); }
    /** Fotoserie im festen Takt, von der App ausgeloest. Endet beim zweiten Druck, bei Moduswechsel und ohne Verbindung. */
    void serieStart(){ if(flieger.fliegt){ sys("Die Mission fotografiert selbst"); return; } serie=true; serieZahl=0; final int s=takt_s; sys("Serie: ein Foto alle "+s+" s"); zeige();
        new Thread(()->{ sende(APP,CAM,0x40,0x02,0xe1,new byte[]{KCODE[0]},"Modus Foto"); try{ Thread.sleep(400); long n=uhr(); while(serie&&linkAuf&&!flieger.fliegt){ sende(APP,CAM,0x40,0x02,0x01,new byte[]{1},"SERIE"); serieZahl++; n+=s*1000L; while(serie&&uhr()<n) Thread.sleep(50); } }catch(InterruptedException e){} serie=false; sys("Serie beendet: "+serieZahl+" Auslösungen"); zeige(); },"serie").start(); }
    void kameraSetze(int n){ kameraWahl.setVisibility(View.GONE); if(filmt){ sys("Erst die Aufnahme stoppen"); return; } serie=false; kameraModus=n; kamModusMs=uhr(); if(linkAuf) sende(APP,CAM,0x40,0x02,0xe1,new byte[]{KCODE[n]},"Modus "+KNAME[n]); frischeUI(); }
    void ausloesen(){
        if(!linkAuf){ sys("Kein Controller verbunden"); return; }
        if(filmt){ sende(APP,CAM,0x40,0x02,0x02,new byte[]{0x00},"STOP"); return; }
        if(serie){ serie=false; return; } if(kameraModus==0&&takt_s>0){ serieStart(); return; }
        final int n=kameraModus; kamModusMs=uhr(); sende(APP,CAM,0x40,0x02,0xe1,new byte[]{KCODE[n]},"Modus "+KNAME[n]);
        nach(400,()->{ if(n==1) sende(APP,CAM,0x40,0x02,0x02,new byte[]{0x01},"REC"); else sende(APP,CAM,0x40,0x02,0x01,new byte[]{(byte)(n==0?1:5)},n==0?"FOTO":"AEB"); }); }

    // ---- Einstellungsblatt rechts ----
    static final String[] REITER={"Flug","Kamera","Funk","Mission","Info"};
    void blattZu(){ boolean war=reiter>=0; reiter=-1; if(war&&flach()) lage(); blatt.setVisibility(View.GONE); blattWerte.clear(); }
    void blattAuf(int n){
        boolean neu=reiter<0; if(reiter!=n) ((ScrollView)blattInhalt.getParent()).scrollTo(0,0); reiter=n; if(neu&&flach()){ minikarte.setzeGross(false); lage(); } kameraWahl.setVisibility(View.GONE); blattWerte.clear(); blattInhalt.removeAllViews(); blattReiter.removeAllViews(); final String[] rt=n>=Folgen.AB?Folgen.REITER:REITER; final int rab=n>=Folgen.AB?Folgen.AB:0;
        for(int i=0;i<rt.length;i++){ final int k=i+rab; Button b=knopf(rt[i],0,v -> blattAuf(k)); if(flach()){ Sprache.groesse(b,13); int luft=Sprache.nr==0?0:dp(3); b.setPadding(luft,0,luft,0); } farbe(b,k==n?FELD:0,10); b.setTextColor(k==n?0xffffffff:0xff9aa4ae); blattReiter.addView(b,new LinearLayout.LayoutParams(0,VOLL,1)); }
        blattReiter.addView(new RundKnopf(this,Symbol.KREUZ,"",v -> blattZu()){{ setze(Symbol.KREUZ,"",0,0xffffffff); Sprache.sag(this,"Schließen"); }},new LinearLayout.LayoutParams(dp(44),VOLL));
        java.util.Locale L=java.util.Locale.GERMANY;
        if(n==0){ titel("Flugmodus"); Steuerung.Modus[] t=Steuerung.Modus.values(); String[] nm=new String[t.length]; for(int i=0;i<t.length;i++) nm[i]=t[i].name; wahl(nm,tempo.ordinal(),i -> { tempo=t[i]; zeige(); blattAuf(0); });
            hinweis(String.format(L,"Bis %.0f m/s, steigen bis %.1f m/s, drehen bis %.0f°/s. Gilt für die Bildschirmknüppel.",tempo.weit,tempo.hoch,tempo.gier));
            if(gesperrt()){ titel("Drohne nicht freigegeben"); hinweis("Sie fliegt jetzt höchstens 30 m hoch und 50 m weit. V-Stick, Folgen und Mission gehen nur bis 20 m um den Startpunkt, dahinter nimmt sie die App nicht an.\n\nFreigeben kann nur DJI Fly: am Boden öffnen, warten, bis das Kamerabild da ist, Hinweise zur Flugzone bestätigen, wieder hierher wechseln. Die Drohne dabei anlassen. Nach jedem Akkuwechsel ist es wieder nötig."); if(!motoren) aktion("DJI Fly öffnen",BLAU,v -> djiFly()); }
            titel("Zustand"); wert("Flugmodus der Drohne",()->frisch(osdMs)?modusName(modus):"–"); wert("Steuerung liegt bei",()->!frisch(osdMs)?"–":ctrlDev==0?"Controller":ctrlDev==1?"App":ctrlName(ctrlDev)); wert("Satelliten",()->frisch(osdMs)?sats+"  (Güte "+gpsStufe+" von 5)":"–"); wert("Kurs",()->frisch(osdMs)&&!Double.isNaN(kurs)?Math.round((kurs+360)%360)+"°":"–"); wert("Startpunkt",()->heimOk?"gesetzt":"–");
            titel("Akku für den Rückweg"); wert("Nötig von hier",()->frisch(akkuMs)?Reserve.noetig(Math.max(0,entfernung()),hoehe)+" %":"–"); wert("Flugzeit bis dahin",()->frisch(akkuMs)&&motoren?Math.round(Reserve.minuten(akku,Math.max(0,entfernung()),hoehe))+" min":"–");
            titel("Sprachansagen"); wahl(new String[]{"Aus","An"},ansagen?1:0,i -> { ansagen=i==1; getSharedPreferences("app",0).edit().putBoolean("ansagen",ansagen).apply(); if(ansagen){ ttsAn(); if(ttsBereit) sprich("Ansagen eingeschaltet"); } blattAuf(0); }); hinweis("Sagt Akku, Höhe, Entfernung, Zielverlust und das Ende eines automatischen Flugs an. Braucht die Sprachausgabe des Geräts.");
            titel("Warntöne"); wahl(new String[]{"Aus","An"},toene?1:0,i -> { toene=i==1; getSharedPreferences("app",0).edit().putBoolean("toene",toene).apply(); if(toene) ton(Warner.ZIEL); blattAuf(0); }); hinweis("Ziel verloren, automatischer Flug zu Ende, Akku reicht nur noch für den Rückweg, Funk weg. Lautstärke wie Medien.");
            titel("Grenzen der App"); schalter("Bergmodus",berg,an->bergSchalter(an)); wert("Steigen bis",()->Math.round(maxHoehe())+" m ab Startpunkt"); wert("Grenze in der Drohne",()->{ double g=freigabe.hoechst(uhr()); return g<1e6?Math.round(g)+" m ab Startpunkt"+(gesperrt()?", nicht freigegeben":""):drohneMax<0?"–":drohneMax+" m ab Startpunkt"; }); if(drohneMax<0&&linkAuf&&frisch(osdMs)) new Thread(()->{ int g=liesDrohneMax(); if(g>0) drohneMax=g; },"grenze-lesen").start(); String[] an=new String[(ANFLUG_MAX-ANFLUG_MIN)/100+1]; for(int i=0;i<an.length;i++) an[i]=weit(ANFLUG_MIN+100*i); regler("Weg zur Mission höchstens",an,(maxAnflug-ANFLUG_MIN)/100,i -> setzeAnflug(ANFLUG_MIN+100*i));
            titel("Anzeige"); schalter("Positionskarte",zeigeKarte,an2 -> { zeigeKarte=an2; getSharedPreferences("app",0).edit().putBoolean("karte",an2).apply(); zeige(); });
            schalter("Solllinie im Missionsflug",zeigeSoll,an2 -> { zeigeSoll=an2; getSharedPreferences("app",0).edit().putBoolean("soll",an2).apply(); zeige(); });
            schalter("Neigungsanzeige im Bild",zeigeWaage,an2 -> { zeigeWaage=an2; getSharedPreferences("app",0).edit().putBoolean("waage",an2).apply(); zeige(); });
            hinweis("Karte unten links – antippen vergrößert sie. Neigungsanzeige: senkrechte Skala = Kameraneigung, Querlinie = Schräglage der Drohne."); }
        if(n==1) kameraBlatt();
        if(n==2){ titel("Verbindung"); wert("Steuerung",()->frisch(funkAufMs)?funkAuf+" %":"–"); wert("Bild",()->frisch(funkAbMs)?funkAb+" %":"–"); wert("Bildrate§Funk",()->frisch(rateMs)?String.format(L,"%.1f Mbit/s",rate):"–"); wert("Kanal",()->frisch(kanalMs)?""+kanal:"–"); wert("Region",()->land==null?"–":land+norm(land));
            titel("Strom vom Controller"); schalter("Laden verweigern",nichtLaden,an -> { nichtLaden=an; getSharedPreferences("app",0).edit().putBoolean("nichtLaden",an).apply(); ladesperre.setze(an&&linkAuf); }); wert("Laden",()->!nichtLaden?"erlaubt":!linkAuf?"Controller nicht verbunden":ladesperre.stand); hinweis("Schont den Akku des Controllers. Braucht Root. Unter "+Ladesperre.AKKU_AUF+" % Akku lädt das Gerät trotzdem.");
            titel("Übertragung ins WLAN"); hinweis("Zeigt das Livebild in VLC auf anderen Geräten im Heimnetz."); aktion(live.an()?"Übertragung stoppen":"Übertragung starten",live.an()?ROT:BLAU,v -> { liveToggle(); blattAuf(2); }); wert("Zuschauer",()->live.an()?""+live.zuschauer():"–"); }
        if(n==3){ titel("Mission"); wert("Geplant",()->missionInfo==null?"nein":"ja"); wert("Fortschritt",()->!stueckweise()?(flieger.fliegt?flieger.runden+" Runden":"–"):flieger.erreicht==0?missionZahl()+" Punkte":flieger.erreicht+" von "+missionZahl()); TextView mi=hinweis(""); blattWerte.add(()->{ String x=missionInfo==null?"Noch keine Mission.":missionInfo; Sprache.setze(mi,x); });
            aktion("1   Auf der Karte planen",FELD,v -> planerAuf()); aktion(flieger.erreicht>0?"2   Mission fortsetzen":"2   Mission fliegen",BLAU,v -> missionStart()); if(flieger.erreicht>0&&!flieger.fliegt){ hinweis("Weiter geht es ab Punkt "+(Flieger.ab(flieger.erreicht,missionZahl())+1)+"."); aktion("Von vorn beginnen",FELD,v -> { if(flieger.fliegt) return; flieger.ende(); flieger.erreicht=0; merkeMission(); blattAuf(3); }); } else hinweis("Die App fliegt die Drohne selbst. Controller und dieses Gerät müssen verbunden bleiben, die App im Vordergrund. Abbrechen mit STOPP"+(knueppelDa()?" oder einem Knüppel am Controller.":".")); aktion("Datei aus Downloads laden",0,v -> ladeMission()); }
        if(n==4){ titel("Vorflug-Check"); wert("Ergebnis",()->{ int o=0; for(String[] z:vorflug()) if(z[2].equals("0")) o++; return o==0?"Bereit":o==1?"1 Punkt offen":o+" Punkte offen"; });
            for(int i=0;i<vorflug().size();i++){ final int k=i; wert(vorflug().get(k)[0],()->{ String[] z=vorflug().get(k); return (z[2].equals("1")?"ok: ":z[2].equals("0")?"offen: ":"")+z[1]; }); }
            hinweis("Was die App selbst prüfen kann. Kompass, Propeller und Luftraum bleiben deine Sache.");
            titel("Sprache"); final int sw=Sprache.wahl(this); wahl(new String[]{"Wie am Gerät",Woerter.NAME[0],Woerter.NAME[1]},sw<2?sw+1:-1,i -> sprache(i-1)); abstand(); wahl(new String[]{Woerter.NAME[2],Woerter.NAME[3],Woerter.NAME[4],Woerter.NAME[5]},sw-2,i -> sprache(i+2));
            titel("Einheiten"); wahl(new String[]{"Meter","Fuß"},Sprache.fuss?1:0,i -> { Sprache.fuss=i==1; getSharedPreferences("app",0).edit().putBoolean("fuss",Sprache.fuss).apply(); neuBeschriften(); }); hinweis("Nur die Anzeige und die Ansagen. Regler rasten weiter in Metern ein.");
            titel("Flugbuch"); wert("Flüge",()->flugbuch.fluege.isEmpty()?"–":flugbuch.fluege.size()+", zusammen "+Math.round(flugbuch.gesamtSek()/60.0)+" min, "+weit(flugbuch.gesamtM())); wert("Letzter Flug",()->flugbuch.fluege.isEmpty()?"–":flugZeile(flugbuch.fluege.get(0))); aktion("Flugbuch zeigen",FELD,v -> zeigeFlugbuch());
            titel("Drohne finden"); wert("Zuletzt gemeldet",()->{ double[] o=flugbuch.ort; if(o==null) return "–"; long s=Math.max(0,(System.currentTimeMillis()-flugbuch.ortZeit)/1000); return (s<90?"vor "+s+" s":s<5400?"vor "+Math.round(s/60.0)+" min":"vor "+Math.round(s/3600.0)+" h")+", "+Math.round(o[2])+" m hoch"; }); wert("Ort",()->{ double[] o=flugbuch.ort; return o==null?"–":String.format(java.util.Locale.ROOT,"%.6f, %.6f",o[0],o[1]); }); aktion("In der Karten-App zeigen",FELD,v -> zeigeDrohne());
            hinweis("Der letzte Ort, den die Drohne gemeldet hat, auch nach einem Verbindungsabriss oder App-Neustart. Bleibt auf diesem Gerät.");
            titel("Drohne"); wert("Akku",()->frisch(akkuMs)?akku+" %":"–"); wert("Spannung",()->frisch(akkuMs)?String.format(L,"%.2f V",spannung):"–"); wert("Startsperre",()->!frisch(osdMs)?"–":startFail==0?"keine":String.format("Code 0x%02x",startFail));
            titel("Controller"); wert("Akku",()->frisch(rcAkkuMs)?rcAkku+" %":"–"); wert("USB",()->linkAuf?"verbunden":"getrennt"); wert("Knüppelmeldung",()->knueppelDa()?"ja":"nein");
            titel("App"); wert("Version",()->version()); aktion("Protokoll ein/aus",FELD,v -> { logAn=!logAn; logScroll.setVisibility(logAn?View.VISIBLE:View.GONE); log.setText(logText()); });
            wert("Flugprotokoll",()->{ java.io.File f=Protokoll.datei(); return f==null?"–":f.getName().replace(".txt","")+", "+Math.max(1,f.length()/1024)+" kB"; }); hinweis("Liegt unter Android/data/"+getPackageName()+"/files/flug, die letzten 12 bleiben. Keine Koordinaten darin.");
            wert("Flugdaten zum Video",()->vd!=null?"läuft, "+vd.zahl()+" Zeilen":vdLetzte==null?"–":vdLetzte); hinweis("Läuft im Flug eine Videoaufnahme, schreibt die App Untertitel (SRT) und eine Spur (GPX) nach files/videodaten. Die SRT-Datei wie das Video benennen, dann zeigt der Player Höhe, Entfernung und Tempo. Enthält Koordinaten.");
            wert("Messung",()->Rekorder.an()?String.format(L,"läuft, %.1f MB",Rekorder.datei().length()/1e6):"aus"); hinweis("Knopf „Messen“ rechts: zeichnet alles außer dem Bild auf. Enthält Koordinaten und Seriennummern, nicht weitergeben. Liegt unter files/messung und bleibt, bis du sie löschst."); }
        if(n>=Folgen.AB) folgen.blatt(n-Folgen.AB);
        for(Runnable x:blattWerte) x.run(); blatt.setVisibility(View.VISIBLE);
    }
    void titel(String t){ TextView a=text(13,0xff8f9aa5); a.setTypeface(Schrift.FETT); Sprache.setze(a,t); a.setPadding(0,dp(16),0,dp(6)); blattInhalt.addView(a); }
    TextView hinweis(String t){ TextView a=text(13,0xffa9b3bd); Sprache.setze(a,t); a.setLineSpacing(dp(2),1); a.setPadding(0,dp(6),0,dp(6)); blattInhalt.addView(a); return a; }
    void wert(String n,java.util.function.Supplier<String> q){ LinearLayout z=new LinearLayout(this); z.setGravity(Gravity.CENTER_VERTICAL); TextView a=text(15,0xffffffff), b=text(15,0xffc8d0d8); Sprache.setze(a,n); a.setMaxWidth(dp(((flach()?hSeite:420)-40)*62/100)); b.setGravity(Gravity.RIGHT); z.setMinimumHeight(dp(38)); z.addView(a); z.addView(b,new LinearLayout.LayoutParams(0,KNAPP,1));
        blattInhalt.addView(z); blattWerte.add(()->Sprache.setze(b,q.get())); }
    void wahl(String[] n,int an,java.util.function.IntConsumer t){ wahl(blattInhalt,n,an,t); }
    void wahl(LinearLayout in,String[] n,int an,java.util.function.IntConsumer t){ LinearLayout z=new LinearLayout(this); z.setBackground(flaeche(FELD,12)); z.setPadding(dp(3),dp(3),dp(3),dp(3)); for(int i=0;i<n.length;i++){ final int k=i; Button b=knopf(n[i],0,v -> t.accept(k)); farbe(b,i==an?BLAU:0,10); z.addView(b,new LinearLayout.LayoutParams(0,VOLL,1)); } in.addView(z,new LinearLayout.LayoutParams(VOLL,dp(46))); }
    void aktion(String t,int col,View.OnClickListener l){ Button b=knopf(t,col,l); LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(VOLL,dp(48)); p.topMargin=dp(8); blattInhalt.addView(b,p); }

    android.widget.FrameLayout.LayoutParams platz(int b,int h,int g,int l,int o,int r,int u){ android.widget.FrameLayout.LayoutParams p=new android.widget.FrameLayout.LayoutParams(b,h,g); p.setMargins(l,o,r,u); return p; }
    android.graphics.drawable.GradientDrawable flaeche(int col,int ecke){ android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable(); g.setColor(col); g.setCornerRadius(dp(ecke)); return g; }
    TextView text(int gr,int col){ TextView t=new TextView(this); t.setTextSize(gr); t.setTextColor(col); if(Schrift.NORMAL!=null) t.setTypeface(Schrift.NORMAL); return t; }
    Button knopf(String t,int col,View.OnClickListener l){ Button b=new Button(this); b.setAllCaps(false); b.setTextColor(0xffffffff); Sprache.groesse(b,14); Sprache.setze(b,t); b.setTypeface(Schrift.FETT); b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(4),0,dp(4),0);
        b.setStateListAnimator(null); farbe(b,col); b.setOnClickListener(l); return b; }
    void farbe(Button b,int col){ farbe(b,col,12); }
    void farbe(Button b,int col,int ecke){ android.graphics.drawable.GradientDrawable g=flaeche(col,ecke); if(col!=0) g.setStroke(dp(1),0x26ffffff);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x55ffffff),g,flaeche(0xffffffff,ecke))); }
    int dp(int v){ return (int)(v*getResources().getDisplayMetrics().density); }
    String version(){ try{ return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }catch(Exception e){ return "?"; } }
    void nach(long ms, Runnable r){ new Thread(()->{ try{Thread.sleep(ms);}catch(Exception e){} r.run(); }).start(); }

    /** Oberflaeche an den Zustand anpassen. */
    void zeige(){ ui.post(this::frischeUI); }
    void frischeUI(){ if(karte==null) return;
        kScharf.setze(scharf?Symbol.OFFEN:Symbol.ZU,scharf?"Scharf":"Gesichert",scharf?0xffc77700:RundKnopf.GLAS,0xffffffff);
        kFlug.setze(motoren?Symbol.LANDEN:Symbol.START,motoren?"Landen":"Start",RundKnopf.GLAS,motoren||scharf?0xffffffff:0x80ffffff);
        kVStick.setze(Symbol.STICK,joyStrom?"V-Stick an":"V-Stick",joyStrom?BLAU:RundKnopf.GLAS,0xffffffff);
        kFolgen.setze(Symbol.FOLGEN,"Folgen",sicht.an||sicht.programm!=null?BLAU:RundKnopf.GLAS,0xffffffff);
        kMission.setze(Symbol.ROUTE,"Mission",flieger.fliegt&&flieger.programm()==null?BLAU:RundKnopf.GLAS,0xffffffff);
        kKamera.setze(KSYM[kameraModus],KNAME[kameraModus],RundKnopf.GLAS,0xffffffff);
        boolean mi=Rekorder.an(); long ms=mi?(Rekorder.uhrUs.getAsLong()-Rekorder.seitUs)/1000000:0; kMess.setze(Symbol.MESSEN,mi?String.format("%d:%02d",ms/60,ms%60):"Messen",mi?ROT:RundKnopf.GLAS,0xffffffff);
        if(filmt&&filmAb==0) filmAb=uhr(); if(!filmt) filmAb=0;
        ausloeser.setze(kameraModus==1||serie,filmt||serie); long s=filmAb==0?0:kamera.filmSek>0?kamera.filmSek:(uhr()-filmAb)/1000;
        boolean ki=kInfo!=null&&linkAuf&&!joyStrom&&reiter<0&&!planer.offen()&&karte.getVisibility()!=View.VISIBLE&&folgen.leiste.getVisibility()!=View.VISIBLE; if(kInfo!=null&&ki!=(kInfo.getVisibility()==View.VISIBLE)) kInfo.setVisibility(ki?View.VISIBLE:View.GONE);
        String kt=serie?"● "+serieZahl+" Fotos":filmt?String.format("● %02d:%02d",s/60,s%60):karteFrei>0&&!ki?String.format(java.util.Locale.GERMANY,"SD %.1f GB",karteFrei/1000.0):""; Sprache.setze(kameraText,kt);
        if(joyStrom!=stickSicht){ stickSicht=joyStrom; padL.los(); padR.los(); padL.setVisibility(joyStrom?View.VISIBLE:View.GONE); padR.setVisibility(joyStrom?View.VISIBLE:View.GONE); if(joyStrom){ blattZu(); kameraWahl.setVisibility(View.GONE); } lage(); }
        boolean ksich=zeigeKarte&&linkAuf&&!planer.offen()&&!joyStrom&&(kInfo!=null||reiter<0&&karte.getVisibility()!=View.VISIBLE); karteSichtbar=ksich;
        if(minikarte!=null&&ksich!=(minikarte.getVisibility()==View.VISIBLE)){ minikarte.setVisibility(ksich?View.VISIBLE:View.GONE); if(!ksich&&minikarte.gross) minikarte.setzeGross(false); }
        if(waage!=null) waage.setVisibility(zeigeWaage&&linkAuf?View.VISIBLE:View.GONE);
        leiste.invalidate(); daten.invalidate(); if(ki) kInfo.invalidate(); if(sicht.an) rahmen.invalidate(); if(minikarte!=null) minikarte.takt(); if(waage!=null&&waage.getVisibility()==View.VISIBLE) waage.invalidate(); if(reiter>=0) for(Runnable x:blattWerte) x.run(); }
    long meldungMs=0;
    /** Anzeige 4x je Sekunde, unabhaengig vom Datenstrom. */
    final Runnable takt = new Runnable(){ public void run(){
        sicht.takt(); warne(); messTakt(); buchTakt(); videoTakt(); frischeUI(); folgen.zeige(); planer.takt(); long s=schreibt; if(s!=0&&uhr()-s>1500&&!klemmt){ klemmt=true; sys("Controller nimmt keine Daten an: am Controller übernehmen"); } else if(s==0) klemmt=false;
        if(meldung.getAlpha()==1 && uhr()-meldungMs>6000) meldung.animate().alpha(0).setDuration(400);
        ui.postDelayed(this,250); } };

    // ---- Messschrieb ----
    private java.io.File messOrdner(){ java.io.File o=getExternalFilesDir("messung"); return o!=null?o:new java.io.File(getFilesDir(),"messung"); }
    private void messMerke(boolean an){ getSharedPreferences("app",0).edit().putBoolean("messung",an).apply(); }
    /** Antippen: an. Mit laufenden Motoren setzt jedes weitere Antippen einen Merker, nach der Landung hoert es auf. */
    private void messen(){ if(!Rekorder.an()){ messAn(); return; } if(motoren){ Rekorder.text('M',"Merker"); sys("Merker gesetzt. Beenden geht nach der Landung"); return; }
        java.io.File f=Rekorder.datei(); int v=Rekorder.verloren; messMerke(false); Protokoll.i(TAG,"MESSUNG aus"); Rekorder.ende(0); sys("Messung gespeichert"+(f==null?"":String.format(java.util.Locale.GERMANY,": %.1f MB",f.length()/1e6))+(v>0?", "+v+" Einträge verloren":"")); zeige(); }
    private boolean messAn(){ Rekorder.uhrUs=()->android.os.SystemClock.elapsedRealtimeNanos()/1000; String n="messung-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(new java.util.Date())+".m4k.gz", x=Rekorder.los(messOrdner(),n); if(x!=null){ sys("Messung startet nicht: "+x); return false; }
        messMerke(true); messKopf(); geraetMs=0; Protokoll.i(TAG,"MESSUNG an"); sys("Messung läuft. Antippen im Flug setzt einen Merker"); zeige(); return true; }
    private void messKopf(){ Rekorder.text('E',"app "+version()+" "+android.os.Build.MODEL+" android="+android.os.Build.VERSION.RELEASE+" uhrzeit="+System.currentTimeMillis()+" laufzeit="+uhr()); Rekorder.text('E',"werte "+sicht.art+" "+sicht.werte.alsText()); Rekorder.text('E',"flug modus="+tempo+" berg="+berg+" deckel="+Flieger.deckel+" laden_verweigern="+nichtLaden); org.json.JSONObject j=missionJson; if(j!=null) Rekorder.text('E',"mission "+j); }
    /** Nach einem Absturz mitten in der Messung gleich weiter aufzeichnen (neue Datei). */
    private void messWieder(){ if(Rekorder.an()||!getSharedPreferences("app",0).getBoolean("messung",false)) return; long j=0; java.io.File[] l=messOrdner().listFiles(); if(l!=null) for(java.io.File f:l) j=Math.max(j,f.lastModified()); if(Math.abs(System.currentTimeMillis()-j)<600000) messAn(); else messMerke(false); }
    private long geraetMs=0; private org.json.JSONObject messMission=null;
    private void messTakt(){ String x=Rekorder.fehler; if(x!=null){ Rekorder.fehler=null; messMerke(false); sys("Messung beendet: "+x); } if(!Rekorder.an()) return; org.json.JSONObject mj=missionJson; if(mj!=messMission){ messMission=mj; if(mj!=null) Rekorder.text('E',"mission "+mj); }
        if(uhr()-geraetMs<5000) return; geraetMs=uhr(); try { Intent a=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); Runtime r=Runtime.getRuntime(); Sehen s=sicht.sehen;
            Rekorder.text('G',String.format(java.util.Locale.ROOT,"{\"akku\":%d,\"grad\":%.1f,\"strom\":%d,\"heiss\":%b,\"speicherMB\":%d,\"decMs\":%.1f,\"msErk\":%.0f,\"jeSek\":%.1f,\"verloren\":%d,\"modus\":\"%s\",\"berg\":%b}",a==null?-1:a.getIntExtra("level",-1),a==null?0:a.getIntExtra("temperature",0)/10.0,a==null?-1:a.getIntExtra("plugged",-1),heiss,(r.totalMemory()-r.freeMemory())>>20,livebild.decMs,s==null?0:s.msErk,s==null?0:s.jeSek,Rekorder.verloren,tempo,berg)); } catch(RuntimeException e){ Protokoll.e(TAG,"MESSUNG Geraet",e); } }
    /** Ein Reglerschritt: was die App will, was sie weiss und wie alt es ist. */
    private String schrieb(float[] w){ return String.format(java.util.Locale.ROOT,"{\"aus\":%s,\"stick\":%b,\"scharf\":%b,\"osdAlter\":%d,\"tut\":%s,\"innen\":%s}",w==null?"null":"["+w[0]+","+w[1]+","+w[2]+","+w[3]+"]",joyStrom,scharf,uhr()-osdMs,org.json.JSONObject.quote(sicht.programm==null?"":sicht.tut()),flieger.innen()); }
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e){ if(Rekorder.an()&&(e.getActionMasked()!=android.view.MotionEvent.ACTION_MOVE)) Rekorder.text('U',"{\"was\":"+e.getActionMasked()+",\"x\":"+Math.round(e.getX(e.getActionIndex()))+",\"y\":"+Math.round(e.getY(e.getActionIndex()))+"}"); return super.dispatchTouchEvent(e); }

    private boolean klemmt=false; volatile boolean toene=true; private final Warner warner=new Warner(); private android.media.ToneGenerator ton;
    /** Toene fuer alles, was der Pilot wissen muss, ohne aufs Display zu sehen. Die Lautstaerke bleibt, wie sie am Geraet eingestellt ist. */
    private void warne(){ if(berg&&motoren&&hoehe>120){ if(!hochGewarnt){ hochGewarnt=true; sys("Über 120 m ab Startpunkt: Höhe über Grund prüfen"); if(toene) ton(Warner.ZIEL); } } else if(hoehe<115) hochGewarnt=false;
        int w=warner.pruefe(uhr(),motoren,flieger.fliegt,sicht.verfolger()!=null,sicht.zustand(),frisch(akkuMs)?akku:-1,Reserve.noetig(Math.max(0,entfernung()),hoehe),osdMs==0?0:uhr()-osdMs); if(ansagen){ String a=ansage.pruefe(uhr(),motoren,frisch(akkuMs)?akku:-1,hoehe,entfernung(),w,Sprache.fuss); if(a!=null) sprich(a); } if(w==Warner.KEIN) return; Protokoll.i(TAG,"TON "+w); if(w==Warner.AKKU) sys("Akku "+akku+" %: jetzt zurückfliegen"); if(toene) ton(w); }
    // ---- Sprachansagen (seit 5.4) ----
    volatile boolean ansagen=false; private final Ansage ansage=new Ansage(); private android.speech.tts.TextToSpeech tts; private volatile boolean ttsBereit=false;
    private void ttsAn(){ if(tts!=null) return; try { tts=new android.speech.tts.TextToSpeech(getApplicationContext(),st -> { if(st==android.speech.tts.TextToSpeech.SUCCESS) ttsSprache(); else { ttsBereit=false; sys("Auf diesem Gerät ist keine Sprachausgabe installiert: Ansagen bleiben stumm"); } }); } catch(RuntimeException e){ tts=null; sys("Sprachausgabe startet nicht: Ansagen bleiben stumm"); } }
    private void ttsSprache(){ android.speech.tts.TextToSpeech q=tts; if(q==null) return; try { int r=q.setLanguage(new java.util.Locale(Woerter.KURZ[Sprache.nr])); ttsBereit=r!=android.speech.tts.TextToSpeech.LANG_MISSING_DATA&&r!=android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED; if(!ttsBereit) sys("Die Sprachausgabe dieses Geräts kann diese Sprache nicht: Ansagen bleiben stumm"); } catch(RuntimeException e){ ttsBereit=false; } }
    void sprich(String s){ android.speech.tts.TextToSpeech q=tts; Protokoll.i(TAG,"ANSAGE "+s); if(q!=null&&ttsBereit) try { q.speak(Sprache.t(s),android.speech.tts.TextToSpeech.QUEUE_ADD,null,"a"); } catch(RuntimeException e){} }
    // ---- Flugbuch und letzter Ort (seit 5.4) ----
    Flugbuch flugbuch=new Flugbuch();
    private void buchTakt(){ if(flugbuch.takt(System.currentTimeMillis(),frisch(osdMs)&&uhr()-osdMs<1500,motoren,lat,lon,hoehe,entfernung(),frisch(akkuMs)?akku:0)) sichereBuch(); }
    private void sichereBuch(){ try { getSharedPreferences("flugbuch",0).edit().putString("buch",flugbuch.text()).apply(); } catch(RuntimeException e){} }
    private static String flugZeile(Flugbuch.Flug f){ return (f.sek<90?f.sek+" s":Math.round(f.sek/60.0)+" min")+", "+Math.round(f.hoch)+" m hoch, "+weit(f.weit)+" weit, Akku "+f.akkuVon+" → "+f.akkuBis+" %"; }
    private void zeigeFlugbuch(){ StringBuilder b=new StringBuilder(); java.text.SimpleDateFormat d=new java.text.SimpleDateFormat("dd.MM.yy HH:mm",java.util.Locale.ROOT); for(Flugbuch.Flug f:flugbuch.fluege) b.append(d.format(new java.util.Date(f.start))).append("   ").append(Sprache.t(flugZeile(f))).append("\n");
        new android.app.AlertDialog.Builder(this).setTitle(Sprache.t("Flugbuch")).setMessage(b.length()==0?Sprache.t("Noch kein Flug aufgezeichnet."):b.toString().trim()).setPositiveButton("OK",null).show(); }
    private void zeigeDrohne(){ double[] o=flugbuch.ort; if(o==null){ sys("Die Drohne hat noch keinen Ort gemeldet"); return; } try { startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(String.format(java.util.Locale.ROOT,"geo:%.6f,%.6f?q=%.6f,%.6f(Mini4K)",o[0],o[1],o[0],o[1])))); } catch(RuntimeException e){ sys("Keine Karten-App installiert: Ort steht oben"); } }
    private int geraetAkku(){ try { return ((android.os.BatteryManager)getSystemService(BATTERY_SERVICE)).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY); } catch(RuntimeException e){ return -1; } }
    // ---- Vorflug-Check (seit 5.4) ----
    private java.util.List<String[]> vfListe; private long vfMs=0;
    /** Je Zeile {Name, Wert, "1" = in Ordnung, "0" = offen, "" = nur zur Kenntnis}. */
    java.util.List<String[]> vorflug(){ long j=uhr(); if(vfListe!=null&&j-vfMs<200) return vfListe; java.util.List<String[]> l=new java.util.ArrayList<>(); boolean daten=frisch(osdMs)&&j-osdMs<1500, ak=frisch(akkuMs), rk=frisch(rcAkkuMs), bild=j-livebild.letztesMs<600; int g=geraetAkku();
        l.add(new String[]{"Controller",linkAuf?"verbunden":"getrennt",linkAuf?"1":"0"}); l.add(new String[]{"Flugdaten",daten?"kommen an":"keine",daten?"1":"0"});
        l.add(new String[]{"GPS",sats+" Satelliten",daten&&sats>=8&&(lat!=0||lon!=0)?"1":"0"}); l.add(new String[]{"Startpunkt",heimOk?"gesetzt":"noch nicht gesetzt",heimOk?"1":"0"});
        l.add(new String[]{"Akku Drohne",ak?akku+" %":"–",ak&&akku>=Math.max(30,Flieger.AKKU_MIN+5)?"1":"0"}); l.add(new String[]{"Akku Controller",rk?rcAkku+" %":"–",rk&&rcAkku>=20?"1":"0"}); l.add(new String[]{"Akku dieses Geräts",g<0?"–":g+" %",g<0?"":g>=20?"1":"0"});
        l.add(new String[]{"Speicherkarte",fotosFrei<0?"unbekannt":fotosFrei==0?"voll oder fehlt":"Platz für "+fotosFrei+" Fotos",fotosFrei<0?"":fotosFrei>0?"1":"0"});
        l.add(new String[]{"Startsperre",!daten?"–":startFail==0?"keine":String.format("Code 0x%02x",startFail),daten&&startFail==0?"1":"0"}); l.add(new String[]{"Livebild",bild?"läuft":"steht",bild?"1":"0"});
        l.add(new String[]{"Freigabe von DJI Fly",!daten?"–":gesperrt()?"fehlt, Höhe und Entfernung sind begrenzt":"vorhanden",""}); l.add(new String[]{"Flugzaun",Flieger.zaunFeld==null?"aus":"an",""});
        vfListe=l; vfMs=j; return l; }
    // ---- Flugdaten zum Video (seit 5.4) ----
    private Videodaten vd; private java.io.File vdOrdner; private long vdAb=0, vdGesichert=0; private String vdLetzte=null; private final java.text.SimpleDateFormat vdIso=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'",java.util.Locale.ROOT), vdUhr=new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT);
    /** Laeuft eine Videoaufnahme im Flug, entsteht je Sekunde eine Untertitelzeile und ein Punkt der Spur. */
    private void videoTakt(){ boolean an=filmt&&motoren&&frisch(osdMs)&&(lat!=0||lon!=0);
        if(an&&vd==null){ try { vdOrdner=new java.io.File(getExternalFilesDir(null),"videodaten"); vdOrdner.mkdirs(); vdIso.setTimeZone(java.util.TimeZone.getTimeZone("UTC")); vd=new Videodaten("video-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(new java.util.Date())); vdAb=uhr(); vdGesichert=uhr(); } catch(RuntimeException e){ vd=null; return; } }
        if(vd==null) return;
        if(an){ java.util.Date d=new java.util.Date(); String z=String.format(java.util.Locale.ROOT,"%s   H %.1f m   D %.0f m   %.1f m/s   %d %%   %.0f°\n%.6f, %.6f",vdUhr.format(d),hoehe,Math.max(0,entfernung()),Math.hypot(vNord,vOst),akku,-sicht.neigung(),lat,lon);
            vd.punkt(kamera.filmSek>0?kamera.filmSek:(uhr()-vdAb)/1000,vdIso.format(d),lat,lon,hoehe,Sprache.fuss?Einheit.um(z,true):z); if(uhr()-vdGesichert>5000) sichereVd(); }
        if(!filmt){ sichereVd(); if(vd.zahl()>2){ vdLetzte=vd.name; sys("Flugdaten zum Video gespeichert: "+vd.name); } vd=null; } }
    private void sichereVd(){ Videodaten v=vd; if(v==null||v.zahl()==0) return; vdGesichert=uhr(); final String s=v.srt(), g=v.gpx(), n=v.name; final java.io.File o=vdOrdner; befehle.execute(() -> { for(int i=0;i<2;i++) try(java.io.FileOutputStream f=new java.io.FileOutputStream(new java.io.File(o,n+(i==0?".srt":".gpx")))){ f.write((i==0?s:g).getBytes("UTF-8")); } catch(Exception e){ Protokoll.i(TAG,"VIDEODATEN "+e); } }); }
    void ton(int w){ try { if(ton==null) ton=new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC,100); ton.startTone(w==Warner.ZIEL?android.media.ToneGenerator.TONE_PROP_BEEP2:w==Warner.ENDE?android.media.ToneGenerator.TONE_CDMA_CONFIRM:w==Warner.AKKU?android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK:android.media.ToneGenerator.TONE_CDMA_ABBR_ALERT,w==Warner.AKKU?1500:700); } catch(RuntimeException e){ ton=null; } }
    private Object waerme; volatile boolean heiss=false;
    private void waermeAn(){ if(android.os.Build.VERSION.SDK_INT<29) return; android.os.PowerManager.OnThermalStatusChangedListener l=s->{ boolean h=s>=android.os.PowerManager.THERMAL_STATUS_SEVERE; Protokoll.i(TAG,"WAERME Stufe "+s); if(h&&!heiss) sys("Gerät ist heiß: Erkennung rechnet weniger"); heiss=h; }; waerme=l; getSystemService(android.os.PowerManager.class).addThermalStatusListener(l); }
    private void waermeAus(){ if(waerme!=null) getSystemService(android.os.PowerManager.class).removeThermalStatusListener((android.os.PowerManager.OnThermalStatusChangedListener)waerme); }

    void liveToggle(){
        if(live.an()){ live.stopp(); zeige(); sys("Übertragung aus"); return; }
        // Android 17 laesst Verbindungen im lokalen Netz nur mit dieser Berechtigung zu
        String recht="android.permission.ACCESS_LOCAL_NETWORK";
        if(android.os.Build.VERSION.SDK_INT>=37 && checkSelfPermission(recht)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{recht},8); sys("Bitte lokales Netzwerk erlauben, dann LIVE noch einmal antippen"); return; }
        try { live.start(); String ip="?"; for(java.net.NetworkInterface n:java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) for(java.net.InetAddress a:java.util.Collections.list(n.getInetAddresses()))
                if(a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) ip=a.getHostAddress();
            zeige(); final String wo="LIVE im WLAN: http://"+ip+":"+LiveServer.PORT+"/live.ts (VLC)";
            new Thread(()->{ boolean frei=false; try(java.net.Socket c=new java.net.Socket()){ c.connect(new java.net.InetSocketAddress("127.0.0.1",LiveServer.PORT),1500); frei=true; }catch(Exception e){}      // sperrt das System der App das Netz, kommt nicht einmal das an
                sys(frei?wo:"LIVE gesperrt: Netzzugriff dieser App in den Tablet-Einstellungen erlauben"); },"live-probe").start(); }
        catch(Exception e){ sys("LIVE geht nicht: "+e.getMessage()); }
    }

    /** Die Oberflaeche wird nur fuer Meldungen und bei offenem Protokoll bemueht. */
    volatile boolean logAn=false;
    void logLine(String dir, String text){
        synchronized(logBuf){ logBuf.append(dir).append(" ").append(text).append("\n"); if (logBuf.length()>8000) logBuf.delete(0, logBuf.length()-6000); }
        if (dir.equals("SYS")) Protokoll.i(TAG,"MELDUNG "+text); else if (!logAn) return;
        ui.post(() -> {
            if (dir.equals("SYS")) { Sprache.setze(meldung,text); meldung.animate().cancel(); meldung.setAlpha(1); meldungMs=uhr(); }
            if (logAn) { log.setText(logText()); logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN)); }
        });
    }
    private String logText(){ synchronized(logBuf){ return logBuf.toString(); } }
    void sys(String s){ logLine("SYS", s); }

    // ---- Hilfen ---------------------------------------------------------------
    static void setBits(byte[] buf,int start,int width,int value){
        for(int i=0;i<width;i++){ int pos=start+i; if(((value>>i)&1)==1) buf[pos/8]|=(1<<(pos%8)); else buf[pos/8]&=~(1<<(pos%8)); } }
    static int i16(byte[] d,int o){ return (short)((d[o]&0xff)|((d[o+1]&0xff)<<8)); }
    static void putLE(byte[] d,int o,int v){ d[o]=(byte)(v&0xff); d[o+1]=(byte)((v>>8)&0xff); d[o+2]=(byte)((v>>16)&0xff); d[o+3]=(byte)((v>>24)&0xff); }
    static byte[] hexToBytes(String s){ int n=s.length()/2; byte[] b=new byte[n]; for(int i=0;i<n;i++) b[i]=(byte)Integer.parseInt(s.substring(i*2,i*2+2),16); return b; }
    String name(String k){ String n=namen.get(k); return n==null?"?":n; }
    static String modusName(int m){ switch(m){ case 1:return "ATTI"; case 6:return "GPS"; case 9:return "KREIS"; case 33:return "LANDUNG (erzwungen)"; case 10:return "START"; case 11:return "AUTO-START"; case 12:return "LANDUNG"; case 14:return "WEGPUNKTE"; case 15:return "RÜCKKEHR"; case 17:return "JOYSTICK"; case 31:return "SPORT"; case 41:return "MOTORSTART"; default:return "?"+m; } }

    String readAsset(String n) throws Exception {
        InputStream is = getAssets().open(n);
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[16384]; int k; while ((k = is.read(b)) > 0) o.write(b, 0, k); is.close(); return o.toString("UTF-8");
    }
    void ladeNamen(){ try { org.json.JSONObject o=new org.json.JSONObject(readAsset("namen.json"));
        for (java.util.Iterator<String> it=o.keys(); it.hasNext();){ String k=it.next(); namen.put(k,o.getString(k)); } } catch(Exception e){} }

    /** Warum die Motoren stehen geblieben sind (03/43 Byte 50), null = gewoehnlich. */
    static String motorHalt(int c){ return c==0?null:c==95?"Motoren gestoppt: Ein Motor läuft schwer oder stößt an. Propeller prüfen":String.format("Motoren gestoppt, Grund der Drohne: Code %d",c); }
    /** Am Boden zu DJI Fly wechseln: Diese App gibt den Controller frei und beendet sich. Beim naechsten Oeffnen holt sie ihn sich zurueck und beendet DJI Fly. */
    void djiFly(){ if(motoren||flieger.fliegt){ sys("Nur am Boden, Motoren aus"); return; } Intent i=getPackageManager().getLaunchIntentForPackage("dji.go.v5"); if(i==null){ sys("DJI Fly ist auf diesem Gerät nicht installiert"); return; }
        Protokoll.i(TAG,"WECHSEL zu DJI Fly"); schliesse(); startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finishAndRemoveTask(); }

    void rootStopFly(){ new Thread(()->{ try {
        Process p = Runtime.getRuntime().exec(new String[]{"su","-c","am force-stop dji.go.v5"});
        int r = p.waitFor(); Protokoll.i(TAG,"DJI Fly per Root beenden: "+(r==0?"ok":"Fehler "+r));
    } catch (Exception e) { Protokoll.i(TAG,"DJI Fly nicht per Root beendet: "+e); } }).start(); }

    // ---- Joystick-View --------------------------------------------------------
    class StickView extends View {
        /** Abstand des Anschlags vom Rand in dp; auf dem Tablet genau die bisherigen 70 Bildpunkte. */ static final float RAND=70/1.5f;
        final boolean links; float nx=0, ny=0; int pointer=-1;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        StickView(Context c, boolean links){ super(c); this.links=links; Sprache.sag(this,links?"Knüppel links: hoch, runter, drehen":"Knüppel rechts: vor, zurück, seitlich"); }
        @Override protected void onDraw(Canvas cv){
            float d=getResources().getDisplayMetrics().density, x=getWidth()/2f, y=getHeight()/2f, ra=x-24*d;
            p.setStyle(Paint.Style.FILL); p.setColor(0x40101418); cv.drawCircle(x,y,ra,p); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f*d); p.setColor(0x99ffffff); cv.drawCircle(x,y,ra,p);
            String[] t=links?new String[]{"hoch","runter","↺","↻"}:new String[]{"vor","zurück","links","rechts"};
            p.setStyle(Paint.Style.FILL); p.setColor(0xccffffff); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(12*d);
            for(int i=0;i<4;i++) t[i]=Sprache.t(t[i]); cv.drawText(t[0],x,y-ra+20*d,p); cv.drawText(t[1],x,y+ra-12*d,p); if(links) p.setTextSize(20*d); cv.drawText(t[2],x-ra+(links?18:24)*d,y+(links?7:4)*d,p); cv.drawText(t[3],x+ra-(links?18:24)*d,y+(links?7:4)*d,p);
            float cx=x+nx*(x-RAND*d), cy=y-ny*(y-RAND*d); p.setColor(pointer>=0?0xffffffff:0xd9ffffff); p.setShadowLayer(6*d,0,2*d,0x80000000); cv.drawCircle(cx,cy,32*d,p); p.clearShadowLayer(); }
        @Override public boolean onTouchEvent(MotionEvent e){
            int act=e.getActionMasked();
            if(act==MotionEvent.ACTION_DOWN||act==MotionEvent.ACTION_POINTER_DOWN){ if(pointer<0){ pointer=e.getPointerId(e.getActionIndex()); set(e); removeCallbacks(halten); post(halten); } }
            else if(act==MotionEvent.ACTION_MOVE){ set(e); }
            else if(act==MotionEvent.ACTION_UP||act==MotionEvent.ACTION_CANCEL||(act==MotionEvent.ACTION_POINTER_UP&&e.getPointerId(e.getActionIndex())==pointer)){
                los(); }
            return true;
        }
        /** Knueppel loslassen (auch beim Drehen des Tablets): sofort Mittelstellung. */
        void los(){ pointer=-1; nx=0; ny=0; mappe(); invalidate(); }
        void set(MotionEvent e){ int idx=e.findPointerIndex(pointer); if(idx<0) return;
            float d=getResources().getDisplayMetrics().density, w=getWidth()/2f-RAND*d, h=getHeight()/2f-RAND*d;
            nx=Math.max(-1,Math.min(1,(e.getX(idx)-getWidth()/2f)/w));
            ny=Math.max(-1,Math.min(1,-(e.getY(idx)-getHeight()/2f)/h));
            mappe(); invalidate(); }
        /** Ruhig gehaltener Finger liefert keine Ereignisse: solange er liegt, Wert alle 100 ms bestaetigen (haengt die Oberflaeche, greift der Totmann). */
        final Runnable halten=new Runnable(){ public void run(){ if(pointer>=0){ mappe(); postDelayed(this,100); } } };
        void mappe(){
            if(links){ lx=nx; ly=ny; linksMs=uhr(); } else { rx=nx; ry=ny; rechtsMs=uhr(); }
        }
    }
}
