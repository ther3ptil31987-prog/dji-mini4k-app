package de.mini4k.bruecke;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.PixelCopy;
import android.view.SurfaceView;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Verbindet Livebild, Erkennung und Flugprogramme mit der App. Bildauswertung in eigenem Thread; Steuerung, Telemetrie und Livebild warten nie darauf.
 *  Ein Bild wird nur ausgewertet, wenn der Decoder ein neues geliefert hat: Steht das Livebild, merkt das der Verfolger und bremst. */
final class Sicht implements Verfolger.Welt {
    static final int BW=960, BH=540; /** Rechenkerne fuer die Erkennung, 0 = halbe Kernzahl, hoechstens 4 */ static int kerne=0;
    private final MainActivity m; final Werte werte=new Werte(); final Fundbuch buch=new Fundbuch(); final Weg weg=new Weg();
    volatile Sehen sehen; /** Erkennung eingeschaltet */ volatile boolean an=false; volatile String fehler; volatile Flieger.Programm programm; volatile int art=Verfolger.HINTER; volatile double msKopie=0; volatile int bilder=0, fehlbilder=0;
    private volatile Thread th; private HandlerThread kopier; private Handler kh; private final ExecutorService kamera=Executors.newSingleThreadExecutor(); private volatile int kModus=-1; private double la0,lo0; private boolean liefen=false; private volatile boolean eigenesVideo=false;
    Sicht(MainActivity m){ this.m=m; android.content.SharedPreferences s=m.getSharedPreferences("verfolgung",0); werte.ausText(s.getString("werte",null)); art=Math.max(0,Math.min(5,s.getInt("art",1))); nachWerten(); }

    // ---- Einstellungen ----
    void setze(String id,double x){ werte.setze(id,x); merke(); } void merke(){ nachWerten(); m.getSharedPreferences("verfolgung",0).edit().putString("werte",werte.alsText()).putInt("art",art).apply(); Rekorder.text('E',"werte "+art+" "+werte.alsText()); }
    private void nachWerten(){ Reserve.rest=(int)werte.g("rest"); Flieger.AKKU_MIN=(int)werte.g("autostopp"); }

    // ---- Erkennung ein/aus ----
    synchronized void schalte(boolean ein){ if(ein==an) return; if(!ein&&programm!=null){ m.sys("Erst anhalten"); return; } an=ein; if(ein){ fehler=null; Thread t=new Thread(this::lauf,"sicht"); th=t; t.start(); } else { th=null; Sehen s=sehen; if(s!=null){ s.loese(); s.funde=new java.util.ArrayList<>(); s.spuren.leere(); } } }
    void ende(){ an=false; th=null; kamera.shutdownNow(); }

    private void lauf(){ Thread ich=Thread.currentThread(); android.os.Process.setThreadPriority(2);
        try { if(sehen==null){ java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream(5000000); try(java.io.InputStream i=m.getAssets().open("nanodet_416x256.onnx")){ byte[] b=new byte[65536]; int n; while((n=i.read(b))>0) o.write(b,0,n); }
                Erkenner.xnn=true; Sehen s=new Sehen(new Erkenner(o.toByteArray(),416,256,kerne>0?kerne:Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2))),werte); sehen=s; Protokoll.i(MainActivity.TAG,"SICHT Modell geladen"); }
        } catch(Throwable e){ Protokoll.e(MainActivity.TAG,"SICHT Modell",e); fehler="Erkennung startet nicht: "+e.getMessage(); an=false; m.sys(fehler); return; }
        Bitmap b=Bitmap.createBitmap(BW,BH,Bitmap.Config.ARGB_8888); int[] px=new int[BW*BH]; int letzt=m.livebild.bilder, schlecht=0; final Sehen s=sehen;
        while(th==ich){ try {
                int n=m.livebild.warte(letzt,500); if(n==letzt) continue; letzt=n; long t=m.livebild.letztesAn, t0=System.nanoTime(); s.schone=m.heiss; if(!kopiere(b)){ fehlbilder++; Thread.sleep(40); continue; }
                b.getPixels(px,0,BW,0,0,BW,BH); msKopie+=((System.nanoTime()-t0)/1e6-msKopie)*0.1; s.bild(px,BW,BH,t); if(Rekorder.an()) try { Rekorder.text('B',schrieb(s,t)); } catch(RuntimeException e){ Rekorder.text('L',"FEHLER Schrieb "+e); } bilder++; if(bilder%100==0) Protokoll.i(MainActivity.TAG,String.format(java.util.Locale.ROOT,"SICHT MESS Erkennung %.0f ms, Bild %.0f ms, %.1f/s, Kopie %.0f ms, Decoder %.0f ms, fehl %d, Alter %d ms",s.msErk,s.msBild,s.jeSek,msKopie,m.livebild.decMs,fehlbilder,MainActivity.uhr()-t)); schlecht=0; if(th!=ich) break;
                String a=s.antwort; if(a!=null){ s.antwort=null; if(!a.contains("ausgewählt")) m.sys(a); } a=s.spuren.meldung; if(a!=null){ s.spuren.meldung=null; m.sys(a); }
                if(buch.an){ List<Fundbuch.Eintrag> neu=buch.trage(s.spuren.sichtbar(t),s.lage.zu((t-werte.g("verzug"))/1000.0),s.lage.tx,la0,lo0,t); if(!neu.isEmpty()) m.sys(neu.size()==1?Fund.NAME[neu.get(0).art]+" "+neu.get(0).nr+" eingetragen":neu.size()+" Objekte eingetragen"); }
                m.rahmen.postInvalidate(); if(m.heiss&&programm==null) Thread.sleep(Math.min(200,(System.nanoTime()-t0)/1000000));      // ohne Flugprogramm: halb so viel rechnen
            } catch(InterruptedException e){ break; }
            catch(Throwable e){ Protokoll.e(MainActivity.TAG,"SICHT Bild",e); if(++schlecht>=5){ fehler="Erkennung angehalten: "+e; an=false; th=null; m.sys("Erkennung angehalten (Fehler)"); } } }
        b.recycle(); m.rahmen.postInvalidate(); }

    /** Was die Erkennung in diesem Bild gesehen hat, fuer den Messschrieb. */
    private String schrieb(Sehen s,long t){ java.util.Locale L=java.util.Locale.ROOT; StringBuilder b=new StringBuilder(200); b.append(String.format(L,"{\"t\":%d,\"zustand\":%d,\"msErk\":%.0f,\"msBild\":%.0f,\"neigung\":%.1f",t,s.spuren.zustand(),s.msErk,s.msBild,neigung())); Spuren.Spur q=s.spuren.ziel(); if(q!=null) b.append(String.format(L,",\"ziel\":[%d,%d,%.4f,%.4f,%.4f,%.4f,%d]",q.nr,q.art,q.x,q.y,q.w,q.h,t-q.gesehen)); Verfolger v=s.verfolger; if(v!=null){ b.append(String.format(L,",\"abstand\":%.2f,\"nach\":%.3f",v.abstand,v.ort.nach)); if(!Double.isNaN(v.kamera)) b.append(String.format(L,",\"kamSoll\":%.1f",v.kamera)); if(!Double.isNaN(v.elM)) b.append(String.format(L,",\"blick\":%.1f",v.elM)); }
        b.append(",\"funde\":["); int k=0; for(Fund f:s.funde) b.append(k++>0?",":"").append(String.format(L,"[%d,%.3f,%.4f,%.4f,%.4f,%.4f]",f.art,f.guete,f.x,f.y,f.w,f.h)); return b.append("]}").toString(); }

    /** Aktuelles Livebild verkleinert holen. */
    private boolean kopiere(Bitmap b) throws InterruptedException { SurfaceView v=(SurfaceView)m.bildFlaeche; if(!v.getHolder().getSurface().isValid()) return false; if(kopier==null){ kopier=new HandlerThread("bildkopie",0); kopier.start(); kh=new Handler(kopier.getLooper()); }
        final CountDownLatch l=new CountDownLatch(1); final int[] r={-1}; try { PixelCopy.request(v,b,x -> { r[0]=x; l.countDown(); },kh); } catch(IllegalArgumentException e){ return false; } return l.await(400,TimeUnit.MILLISECONDS)&&r[0]==PixelCopy.SUCCESS; }

    // ---- Flugdaten (Empfangsthread, etwa 10-mal je Sekunde) ----
    void telemetrie(){ if(m.motoren&&!liefen){ weg.leer(); } liefen=m.motoren; if(m.lat==0&&m.lon==0) return; if(la0==0&&lo0==0){ la0=m.lat; lo0=m.lon; } double[] p=Flieger.meter(la0,lo0,m.lat,m.lon); if(Math.hypot(p[0],p[1])>20000){ la0=m.lat; lo0=m.lon; buch.leer(); p=new double[2]; }
        Sehen s=sehen; if(s!=null&&!Double.isNaN(m.kurs)) s.lage.flugdaten(m.osdMs/1000.0,p[0],p[1],m.hoehe,m.kurs,neigung()); if(m.motoren&&m.hoehe>0.5&&m.sats>=Flieger.SATS_MIN) weg.merke(m.lat,m.lon,m.hoehe); }

    /** Neue Kameraneigung aus 04/05 (Empfangsthread, 10-mal je Sekunde): Beim Nachfuehren muss jedes Bild zur Neigung von damals passen. */
    void kippt(){ Sehen s=sehen; if(s!=null&&werte.g("neigungart")<0.5) s.lage.kamera(m.gimbalMs/1000.0,neigung()); }

    // ---- Verfolger.Welt ----
    /** Grad nach unten. Die Drohne meldet sie in 04/05; ohne Meldung gilt der Handwert. */
    public double neigung(){ return werte.g("neigungart")<0.5&&neigungDa()?Math.max(-25,Math.min(90,-m.gimbal)):werte.g("neigung"); } boolean neigungDa(){ return MainActivity.uhr()-m.gimbalMs<3000; }
    /** Kamera nachfuehren. Hier zaehlt nach unten positiv, beim Gimbal negativ. */
    @Override public void kamera(double ziel,double rate){ m.kipp.folge(-ziel,-rate); }
    @Override public boolean kameraDa(){ return werte.g("neigungart")<0.5&&m.linkAuf&&MainActivity.uhr()-m.gimbalMs<1500&&!m.kipp.klemmt; }
    @Override public long neigungMs(){ return werte.g("neigungart")<0.5?m.gimbalMs:0; }
    /** Wird die Kamera beim naechsten Folgen von selbst gefuehrt? */ boolean kameraFolgt(){ return werte.an("kamerafolgt")&&kameraDa(); }
    public void foto(){ kamera.execute(()->{ if(m.filmt||eigenesVideo) return; modus(0); m.sende(MainActivity.APP,MainActivity.CAM,0x40,0x02,0x01,new byte[]{1},"AUTO FOTO"); }); }
    public void video(boolean ein){ if(ein==eigenesVideo) return; eigenesVideo=ein; kamera.execute(()->{ if(ein){ if(m.filmt) return; modus(1); m.sende(MainActivity.APP,MainActivity.CAM,0x40,0x02,0x02,new byte[]{1},"AUTO REC"); } else m.sende(MainActivity.APP,MainActivity.CAM,0x40,0x02,0x02,new byte[]{0},"AUTO STOP"); }); }
    @Override public double[] geraet(){ return m.geraetOrt(); }
    /** Spotlight (seit 5.4): Drehrate in Grad/s und Kameraneigung in Grad nach unten, damit das verfolgte Ziel in der Bildmitte bleibt. null = kein sicheres Ziel. */
    float[] spot(){ Sehen s=sehen; long j=MainActivity.uhr(); if(!an||s==null||s.spuren.zustand()!=Spuren.VERFOLGT||j-m.livebild.letztesMs>600) return null; Spuren.Spur z=s.spuren.ziel(); if(z==null) return null;
        double bw=werte.g("bildwinkel"), ex=(z.x-0.5)*bw, ey=(z.y-0.5)*bw*9/16; return new float[]{(float)(Math.abs(ex)<1.5?0:Flieger.grenz(1.3*ex,werte.g("gier"))),(float)(neigung()+0.8*ey)}; }
    public void melde(String t){ m.sys(t); } @Override public long bildAlter(){ return MainActivity.uhr()-m.livebild.letztesMs; }
    private void modus(int k){ if(kModus==k) return; m.sende(MainActivity.APP,MainActivity.CAM,0x40,0x02,0xe1,new byte[]{MainActivity.KCODE[k]},"Modus "+MainActivity.KNAME[k]); kModus=k; m.ui.post(()->{ m.kameraModus=k; m.zeige(); }); try{ Thread.sleep(450); }catch(InterruptedException e){} }

    // ---- Programme starten ----
    Spuren.Spur ziel(){ Sehen s=sehen; return s==null||!an?null:s.spuren.ziel(); } int zustand(){ Sehen s=sehen; return s==null||!an?Spuren.KEIN:s.spuren.zustand(); }
    boolean laeuft(){ return programm!=null&&m.flieger.programm()==programm; }
    Verfolger verfolger(){ Flieger.Programm p=programm; if(p instanceof Programme.Ablauf) p=((Programme.Ablauf)p).jetzt(); return p instanceof Verfolger?(Verfolger)p:null; }
    /** Warum gerade nicht gestartet werden kann, oder null. */
    String hindernis(boolean zielNoetig){
        if(!m.linkAuf) return "Kein Controller verbunden"; if(!m.scharf) return "Erst entsichern: Schloss antippen"; if(m.joyStrom) return "Erst V-Stick ausschalten"; if(m.flieger.fliegt) return "Es läuft schon ein Flug: erst anhalten";
        if(!m.motoren||m.hoehe<1.5) return "Start nur in der Luft, ab 1,5 m"; if(!m.frisch(m.osdMs)||MainActivity.uhr()-m.osdMs>600) return "Keine frischen Flugdaten"; if(m.modus==12||m.modus==33||m.modus==15) return "Erst Landung oder Rückflug beenden"; if(m.sats<8||(m.lat==0&&m.lon==0)) return "Zu wenig GPS ("+m.sats+" Satelliten)"; String nein=m.abweisung(); if(nein!=null) return nein; if(m.gesperrt()&&!m.heimOk) return Freigabe.WAS+"Der Startpunkt ist noch nicht gesetzt.";
        int noetig=Math.max(Flieger.AKKU_START,Reserve.noetig(Math.max(0,m.entfernung()),m.hoehe)+2); if(!m.frisch(m.akkuMs)||m.akku<noetig) return "Akku zu leer: "+m.akku+" %, nötig sind "+noetig+" %";
        if(zielNoetig){ if(!an) return "Erst die Erkennung einschalten"; if(MainActivity.uhr()-m.livebild.letztesMs>600) return "Das Livebild steht"; if(zustand()!=Spuren.VERFOLGT) return "Erst ein Ziel im Bild antippen"; }
        return null; }
    /** Warum hier nur der Rueckweg automatisch geht, oder null. Alle anderen Fluege rechnen mit ebenem Boden auf Hoehe des Startpunkts und wuerden am Hang in den Berg sinken. */
    String auto(){ return m.berg?"Im Bergmodus geht nur der Rückweg automatisch":m.hoehe>Flieger.HOCH_MAX?"Über "+Math.round(Flieger.HOCH_MAX)+" m geht nur der Rückweg automatisch, und der braucht den Bergmodus":null; }
    interface Bau { Flieger.Programm neu(); }
    /** Neuer Verfolger auf das jetzige Ziel, oder null. */
    Verfolger neuer(int art){ Spuren.Spur z=ziel(); Sehen s=sehen; if(z==null||s==null||zustand()!=Spuren.VERFOLGT) return null; Verfolger v=new Verfolger(art,werte,this,z.art); v.danach=new Programme.Rueckweg(werte,this,weg); s.verfolger=v; return v; }

    /** Pruefen, nachfragen, Steuerung holen, losfliegen. */
    void starte(String titel,String text,boolean zielNoetig,Bau bau){ String h=hindernis(zielNoetig); if(h!=null){ m.sys(h); return; }
        String warn=(zielNoetig&&werte.an("kamerafolgt")&&werte.g("neigungart")<0.5&&neigungDa()?"Kamera folgt dem Ziel von selbst (jetzt "+Math.round(neigung())+"° nach unten)":neigungDa()&&werte.g("neigungart")<0.5?"Kamera "+Math.round(neigung())+"° nach unten":"Kameraneigung von Hand: "+Math.round(neigung())+"°")+", Akku "+m.akku+" %, "+m.sats+" Satelliten"+(m.heimOk?"":"\nStartpunkt unbekannt: Entfernung zählt ab hier")+(m.gesperrt()?"\n"+Freigabe.WAS+"bleibt höchstens "+Math.round(Freigabe.KREIS-3)+" m vom Startpunkt und unter 30 m Höhe.":"");
        m.frage(titel,text+"\n\n"+warn+"\n\nDie Drohne sieht keine Hindernisse. Weg frei?\n"+(m.knueppelDa()?"Abbrechen: STOPP oder einen Knüppel am Controller bewegen.":"Abbrechen: STOPP. Der Controller meldet seine Knüppel nicht, sie brechen nicht ab!"),"Zum Losfliegen halten",()->los(zielNoetig,bau)); }
    private void los(boolean zielNoetig,Bau bau){ String x=hindernis(zielNoetig); if(x!=null){ m.sys("Nicht gestartet: "+x); return; } m.notfall.ende(); m.serie=false; m.kipp.klemmt=false; final int h=m.halt, n=m.flieger.nummer(); m.sys("Übernehme die Steuerung …");
        new Thread(()->{ try { kModus=m.filmt?1:-1; if(!m.filmt) kamera.execute(()->modus(werte.an("autovideo")?1:0));
            Flieger.Programm p=null; boolean da=m.holeSteuerung(h); if(da&&m.scharf&&!m.joyStrom&&h==m.halt&&m.vorn){ p=bau.neu(); String nein=p==null||p.heimweg()?null:auto(); if(nein!=null){ m.gibZurueck(h); m.sys("Nicht gestartet: "+nein); return; } if(p!=null){ programm=p; if(m.flieger.los(n,p,m.heimOk&&(m.heimLat!=0||m.heimLon!=0)?new double[]{m.heimLat,m.heimLon}:null)){ Protokoll.i(MainActivity.TAG,"SICHT Programm los: "+name(p)+" "+werte.alsText()); m.ui.post(()->{ if(m.reiter>=5) m.blattZu(); }); m.zeige(); m.sys(name(p)+" läuft. Abbruch: STOPP"); return; } programm=null; } }
            m.gibZurueck(h); if(da&&h==m.halt&&zielNoetig&&p==null) m.sys("Nicht gestartet: Ziel nicht mehr zu sehen");
        } catch(Exception e){ m.sys("Fehler beim Start: "+e.getMessage()); } },"programm-los").start(); }
    static String name(Flieger.Programm p){ return p instanceof Verfolger?Verfolger.NAME[((Verfolger)p).art]:p instanceof Programme.Ablauf?((Programme.Ablauf)p).stand():p instanceof Programme.Rueckweg?"Weg zurück":p==null?"":p.getClass().getSimpleName(); }

    /** Waehrend der Verfolgung eine andere Art waehlen, ohne neu zu starten. */
    void wechsle(int neu){ art=neu; merke(); Verfolger v=verfolger(); if(v==null||!laeuft()||programm!=v||v.art==neu) return; Verfolger x=neuer(neu); if(x==null){ m.sys("Ziel nicht zu sehen: Art nicht gewechselt"); return; } if(m.flieger.wechsle(v,x)){ v.aus(); programm=x; m.sys(Verfolger.NAME[neu]); } else sehen.verfolger=v; }
    void anhalten(){ m.flieger.anhalten("Angehalten: Drohne schwebt, Controller steuert"); }
    /** 4-mal je Sekunde: Programm zu Ende oder abgebrochen? Dann Aufnahme beenden und aufraeumen. */
    private String randWar=null; private long randMs=-60000;
    void takt(){ Flieger.Programm p=programm; String r=p==null?null:m.flieger.rand; if(r!=null&&randWar==null&&MainActivity.uhr()-randMs>15000){ randMs=MainActivity.uhr(); melde(r+". Drohne wartet dort."); } randWar=r; if(p!=null&&m.flieger.programm()!=p){ programm=null; if(p instanceof Verfolger) ((Verfolger)p).aus(); else if(p instanceof Programme.Ablauf) ((Programme.Ablauf)p).aus(); if(eigenesVideo) video(false); if(p instanceof Programme.GeraetFolgen) m.ortAus(); m.kipp.folge(Double.NaN,0); Sehen s=sehen; if(s!=null){ s.verfolger=null; s.suchen=false; } if(p instanceof Programme.Suchflug) buch.an=dauernd; m.zeige(); } }
    /** Objekte auch ohne Suchflug eintragen */ volatile boolean dauernd=false;
    /** Ziel und Abstand fuer das Flugprotokoll. */
    String spurText(){ Verfolger v=verfolger(); String r=m.flieger.rand==null?"":" rand="+m.flieger.rand; if(v==null) return programm==null?"":" tut="+tut()+r; Spuren.Spur q=ziel(); return String.format(java.util.Locale.ROOT," zustand=%d abstand=%.1f neigung=%.0f kamera=%.0f bildAlter=%d%s tut=%s",zustand(),v.abstand,neigung(),v.kamera,bildAlter(),q==null?"":String.format(java.util.Locale.ROOT," ziel=%d/%d x=%.3f y=%.3f h=%.3f",q.nr,q.art,q.x,q.y,q.h),tut()+r); }
    /** Was gerade geschieht, fuer die Anzeige. */
    String tut(){ Flieger.Programm p=programm; if(p==null) return ""; if(p instanceof Programme.Ablauf){ Programme.Ablauf a=(Programme.Ablauf)p; Flieger.Programm q=a.jetzt(); String t=q instanceof Verfolger?((Verfolger)q).tut:q instanceof Programme.Basis?((Programme.Basis)q).tut:""; return a.stand()+": "+t; } return p instanceof Verfolger?((Verfolger)p).tut:p instanceof Programme.Basis?((Programme.Basis)p).tut:""; }
}
