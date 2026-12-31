package de.mini4k.bruecke;

import java.util.ArrayList;
import java.util.List;

/** Fliegt Punkte und Kreise selbst ab: aus Ort und Ziel 20-mal je Sekunde ein Tempo fuer den virtuellen Knueppel (03/8e).
 *  Die Mini 4K beantwortet DJIs Missionsbefehle nicht (Test 2026-12-29), darum steuert die App. Ohne Android, damit simulierbar.
 *  Grundregel: Bei jeder Unklarheit anhalten und die Steuerung zurueckgeben, nie von selbst weiterfliegen. */
final class Flieger {
    interface Drohne { long jetzt(); /** Zeit der letzten Flugdaten */ long osdMs(); boolean motoren(); int modus(); int steuert(); int akku(); int sats();
        double la(); double lo(); double hoehe(); double kurs(); double vNord(); double vOst(); double vHoch(); long sdFrei();
        /** Groesster Knueppelausschlag am Controller 0..1, -1 = Controller meldet ihn nicht. */ double knueppel();
        /** Kameraneigung in Grad, negativ = nach unten, NaN = keine frische Meldung. */ default double neigung(){ return Double.NaN; }
        /** Kamera auf diese Neigung fahren; darf jeden Takt gerufen werden. */ default void kamera(double grad){} /** Dreht der Pilot gerade am Kamera-Raedchen? */ default boolean raedchen(){ return false; }
        /** Was die Drohne selbst zulaesst: Umkreis um den Startpunkt, in dem sie die App annimmt, und Hoehe (m). Siehe Freigabe. */ default double drohneWeit(){ return 1e9; } default double drohneHoch(){ return 1e9; }
        /** Warum die Drohne die App nicht annimmt, soweit sie es meldet, sonst null. */ default String abweisung(){ return null; } /** Wurde gerade der Schalter C/N/S am Controller umgelegt? Dabei nimmt die Drohne der App die Steuerung ab. */ default boolean schalter(){ return false; }
        void foto(); void melde(String t); void neu(); /** Steuerung an den Controller zurueckgeben, danach auf Wunsch landen. */ void zurueck(boolean landen); }
    static final class Auftrag { double[][] wp; /* Breite, Laenge, Hoehe, Blick (NaN = Flugrichtung) */ boolean foto; double tempo=4; int ende=0; /* 0 schweben, 1 zum Startpunkt, 2 landen */
        /** Kameraneigung beim Foto und dazwischen in Grad, NaN = die App laesst die Kamera in Ruhe. */ double neigung=Double.NaN, ruhe=Double.NaN;
        /** Oblique: an jedem Punkt vier Schraegfotos nach Nord, Ost, Sued und West; senkrecht = davor eines nach unten. */ boolean schraeg=false, senkrecht=false;
        /** nachFoto = Mindestabstand zwischen zwei Fotos, belichtet = so lange nach dem Ausloesen nicht bewegen (ms). */ long nachFoto=1000, belichtet=1000; double[] heim; /* Startpunkt oder null */ /** Blickpunkt {Breite, Laenge, Hoehe ueber dem Startpunkt} oder null (seit 5.4): An den Punkten der Mission schaut die Drohne dorthin statt in Flugrichtung, die Kamera neigt sich mit. wp darf je Punkt zwei weitere Werte tragen: eigenes Tempo (0 = wie die Mission) und Kameraneigung ohne Foto (NaN = keine). */ double[] poi; double[] kreis; /* Breite, Laenge, Hoehe, Radius, Richtung (1 = im Uhrzeigersinn) oder null */ }

    /** Freies Flugprogramm (Verfolgung, Kurzvideo, Suche ...). Es sagt nur, was es moechte; pruefen, begrenzen und senden tut immer der Flieger. */
    interface Programm { /** Wunsch {Ost, Nord, hoch in m/s, Drehen in Grad/s} oder null = fertig. */ double[] schritt(Lage l); Grenzen grenzen(); /** Schlussmeldung */ String text(); boolean landen(); /** Der Rueckweg selbst darf auch unter der Akku-Reserve fliegen. */ default boolean heimweg(){ return false; }
        /** Darf das Programm an der Grenze stehen bleiben und warten (Verfolgung: Das Ziel kommt vielleicht zurueck)? Alle anderen kaemen nie an. */ default boolean wartet(){ return false; } }
    /** Ort in Metern gegen den Startort des Programms, x = Ost, y = Nord, auf jetzt hochgerechnet; hx/hy = Startpunkt der Drohne. */
    static final class Lage { long t,osd; /** ungerechnet, Stand osd */ double rx,ry,rh; double dt,x,y,h,kurs,vo,vn,vh,hx,hy; int akku; boolean heim; double la0,lo0; }
    static final class Grenzen { double tempo=5, beschl=ANFAHR, bremse=2.5, gier=45, hMin=2, hMax=60, weit=200; }

    static final int MAX=999, AKKU_START=8, SATS_MIN=7, JOYSTICK=17;
    /** Akku-Stopp fuer den AUTOMATISCHEN Flug (Mission/Verfolgung), vom Nutzer einstellbar 5..50 %, Standard 30. Handflug begrenzt die App nicht. */ static volatile int AKKU_MIN=30;
    static final double V_MAX=10, V_PROBE=2, STEIGEN=2, SINKEN=1.5, GIER=30, HOCH_MAX=118, BREMS=1.2, ANFAHR=1.5, K=0.6, KG=1.2, ABWEG=15;
    /** Ab dieser Entfernung (m) geht es zuegig zum ersten Punkt und heim, sonst reicht der Akku nicht. */ static final double WEIT=300, REISE=8;
    /** Kamera: erlaubte Abweichung beim Foto (Grad), Vorlauf vor der Ankunft (s), laengstes Warten am Punkt (ms). */ static final double KAM_GENAU=1, KAM_VOR=1.5; static final long KAM_WARTE=15000;
    /** So lange (ms) darf ein Programm an einer Grenze festhaengen. */ static final long FEST=5000; private long festSeit=0; private double festX,festY; /** Der Zaun aendert gerade den Wunsch: dann zaehlt Bremsen mehr als sanftes Anfahren. */ private boolean zaun=false;
    /** An welcher Grenze ein freies Programm gerade wartet, in Worten fuer die Anzeige; null = an keiner. Bleibt 1 s stehen, damit die Zeile nicht flackert. */ volatile String rand=null; private long randMs=0;
    static final long RUHE=1000, WIND_MS=2000; static final double WIND_AB=1.5; private long windSeit=0;
    /** Hoechste Hoehe ueber dem Startpunkt fuer den Rueckweg: 118 m, im Bergmodus mehr. Alles andere Automatische bleibt immer unter HOCH_MAX. */
    static final double BERG_MAX=500; static volatile double deckel=HOCH_MAX; private double grenze(){ return prog!=null&&prog.heimweg()?deckel:HOCH_MAX; }

    private final Drohne d; private int lauf=0;
    /** Fertige Punkte; hier geht es nach einer Unterbrechung weiter. */
    volatile int erreicht=0; volatile boolean fliegt=false; volatile int runden=0;
    Flieger(Drohne d){ this.d=d; }

    private static final class Ziel { double la,lo,h,blick; int nr=-1; boolean foto, halt=true, heim=false; /** Kameraneigung beim Foto */ double neigung=Double.NaN; /** gleicher Ort wie das Ziel davor */ boolean bleibt=false; /** schneller als die Mission, 0 = nein */ double tempo=0; /** eigenes Tempo zu diesem Punkt, 0 = wie die Mission */ double eigen=0; Ziel(double a,double o,double z,double b){ la=a; lo=o; h=Math.min(HOCH_MAX,z); blick=b; } }
    private final List<Ziel> weg=new ArrayList<>(); private Auftrag a; private Programm prog; private double[] bezug,heim,basis; private final Lage lage=new Lage(); private double anf=ANFAHR, brs=2.5; private int i;
    private double[] von; private long t0,frist,still,nah,fotoZeit,letztesFoto,kamWarte,schlechtWeg,schlechtHoch,schlechtGier,gutWeg,bremst,ohneGps,letzt,gierSeit; private boolean dran,geprueft,neuesZiel,verdorben; private String grund; private boolean landen;
    private double cx,cy,cz,tx,ty,tz; private double[] cf,mf; private double kamSoll; private boolean amBild; private double gier,gf,mg,kursAlt,winkelAlt,winkelSumme; private long osdAlt; private int fotos; private long sd0; private boolean sdGewarnt;

    /** Vor der Uebernahme der Steuerung holen und an los() geben: ein STOPP dazwischen macht die Nummer ungueltig. */
    synchronized int nummer(){ return ++lauf; }
    /** STOPP, Landen, neue Mission: ab sofort kein Knueppelwert mehr. */
    synchronized void ende(){ lauf++; if(fliegt) ruhe(); fliegt=false; a=null; prog=null; rand=null; }
    /** Wer nicht fotografiert, schaut nach vorn: Kamera auf den Ruhewinkel, auch nach STOPP. */
    private void ruhe(){ if(a!=null&&dran&&!Double.isNaN(a.ruhe)&&d.motoren()) d.kamera(a.ruhe); }
    /** Laeuft gerade ein freies Programm (keine Mission)? */
    synchronized Programm programm(){ return fliegt?prog:null; }
    synchronized boolean los(int n,Auftrag x){
        if(n!=lauf||fliegt) return false; a=x; prog=null; anf=ANFAHR; brs=2.5; weg.clear(); i=0; double la=d.la(), lo=d.lo(), h=d.hoehe(); runden=0; zb=new double[]{la,lo}; zm=zaunMeter(la,lo); zaunSeit=0;
        if(x.kreis!=null){ double[] k=x.kreis, o=meter(k[0],k[1],la,lo); double e=Math.hypot(o[0],o[1]), wx=e<0.5?0:o[0]/e, wy=e<0.5?1:o[1]/e; double[] s=ort(k[0],k[1],wx*k[3],wy*k[3]); double hs=Math.max(h,k[2]), b=Plan.grad(Math.atan2(-wx,-wy));
            weg.add(new Ziel(la,lo,hs,Double.NaN)); weg.add(new Ziel(s[0],s[1],hs,b)); weg.get(1).tempo=reise(x,la,lo,s); weg.add(new Ziel(s[0],s[1],k[2],b)); }
        else { int ab=ab(erreicht,x.wp.length); double[] w=x.wp[ab]; double hs=Math.max(h,w[2]);
            weg.add(new Ziel(la,lo,hs,Double.NaN)); Ziel hin=new Ziel(w[0],w[1],hs,Double.NaN); hin.tempo=reise(x,la,lo,w); weg.add(hin);                      // erst steigen, dann hin, dann hinunter
            double an=d.kurs(); double[] vor={la,lo};
            for(int k=ab;k<x.wp.length;k++){ w=x.wp[k];
                if(x.foto&&x.schraeg){ double[] nach=k+1<x.wp.length?x.wp[k+1]:x.ende==1?x.heim:null; an=richtung(vor,w,an); double[] r=richtungen(an,nach==null?an:richtung(w,nach,an)); vor=w;
                    if(x.senkrecht) weg.add(bild(w,r[0],Gimbal.UNTEN,false)); for(int q=0;q<4;q++) weg.add(bild(w,r[q],x.neigung,q>0||x.senkrecht)); weg.get(weg.size()-1).nr=k; }      // erst mit dem letzten Bild gilt der Punkt als fertig
                else { Ziel z=new Ziel(w[0],w[1],w[2],w[3]); z.nr=k; z.foto=x.foto; z.neigung=x.neigung; z.halt=x.foto||k==x.wp.length-1; if(w.length>4&&w[4]>0) z.eigen=w[4]; if(!x.foto&&w.length>5&&!Double.isNaN(w[5])) z.neigung=w[5]; weg.add(z); } }
            if(x.ende==1&&x.heim!=null){ double hm=h; for(double[] p:x.wp) hm=Math.max(hm,p[2]); weg.add(new Ziel(w[0],w[1],hm,Double.NaN)); weg.add(new Ziel(x.heim[0],x.heim[1],hm,Double.NaN)); weg.get(weg.size()-1).tempo=reise(x,w[0],w[1],x.heim); for(int k=weg.size()-2;k<weg.size();k++) weg.get(k).heim=true; } }
        basis=x.heim!=null?x.heim:new double[]{la,lo};
        return anfang(); }
    private static Ziel bild(double[] w,double blick,double neigung,boolean bleibt){ Ziel z=new Ziel(w[0],w[1],w[2],blick); z.foto=true; z.neigung=neigung; z.bleibt=bleibt; return z; }
    private static double reise(Auftrag x,double la,double lo,double[] z){ double[] m=meter(la,lo,z[0],z[1]); return Math.hypot(m[0],m[1])>WEIT?Math.max(x.tempo,REISE):0; }
    /** Richtung von a nach b in Grad; liegen sie aufeinander, gilt sonst. */
    static double richtung(double[] a,double[] b,double sonst){ double[] m=meter(a[0],a[1],b[0],b[1]); return Math.hypot(m[0],m[1])<1?sonst:Math.toDegrees(Math.atan2(m[0],m[1])); }
    /** Nord, Ost, Sued, West so geordnet, dass die Drohne in Flugrichtung ankommt, immer weiter in eine Richtung dreht und moeglichst mit Blick zum naechsten Punkt endet. */
    static double[] richtungen(double an,double nach){ int s=(int)Math.floorMod(Math.round(an/90),4L), n=(int)Math.floorMod(Math.round(nach/90),4L), dreh=n==(s+1)%4?-1:1; double[] r=new double[4]; for(int q=0;q<4;q++) r[q]=diff(90*Math.floorMod(s+dreh*q,4),0); return r; }
    /** Freies Programm starten. heim = Startpunkt der Drohne oder null (dann gilt der jetzige Ort). */
    synchronized boolean los(int n,Programm p,double[] h){ if(n!=lauf||fliegt) return false; a=null; prog=p; rand=null; weg.clear(); i=0; bezug=new double[]{d.la(),d.lo()}; zb=bezug; zm=zaunMeter(bezug[0],bezug[1]); heim=h==null?new double[]{0,0}:meter(bezug[0],bezug[1],h[0],h[1]); lage.heim=h!=null; return anfang(); }
    /** Laufendes Programm gegen ein anderes tauschen (andere Verfolgungsart). Ort, Grenzen und Pruefungen laufen durch. */
    synchronized boolean wechsle(Programm alt,Programm neu){ if(!fliegt||prog!=alt||alt==null||grund!=null) return false; prog=neu; return true; }
    private boolean anfang(){ cx=cy=cz=gier=tx=ty=tz=0; gf=mg=0; cf=new double[3]; mf=new double[3]; von=null; neuesZiel=true; dran=geprueft=false; grund=null; landen=false; amBild=false; kamSoll=Double.NaN; bremst=still=nah=fotoZeit=letztesFoto=kamWarte=windSeit=festSeit=schlechtWeg=schlechtHoch=schlechtGier=gutWeg=ohneGps=0; osdAlt=0; kursAlt=Double.NaN; winkelAlt=Double.NaN; winkelSumme=0; fotos=0; sd0=d.sdFrei(); sdGewarnt=false;
        t0=letzt=d.jetzt(); fliegt=true; d.neu(); return true; }
    static int ab(int erreicht,int n){ return erreicht>=n?0:Math.max(0,erreicht); }

    /** Von aussen anhalten (App im Hintergrund): bremsen, dann zurueckgeben. */
    synchronized void anhalten(String text){ if(fliegt&&grund==null) bremse(text,false); }
    private void bremse(String text,boolean land){ grund=text; landen=land; bremst=d.jetzt(); }
    private float[] fertig(boolean zurueck){ boolean l=landen; String g=grund; ruhe(); fliegt=false; a=null; prog=null; rand=null; lauf++; if(zurueck) d.zurueck(l); if(g!=null) d.melde(g); d.neu(); return null; }
    private float[] sofort(String text,boolean zurueck){ grund=text; landen=false; return fertig(zurueck); }
    private String stand(){ return a==null||a.kreis!=null?"":" Fertig: "+erreicht+" von "+a.wp.length+"."; }
    private static final float[] NULL={0,0,0,0};

    /** Alle 50 ms: naechster Knueppelwert {vor, rechts, hoch, gier} oder null, wenn der Flieger nicht steuert. */
    synchronized float[] schritt(){
        if(!fliegt) return null; long t=d.jetzt(); double dt=Math.max(0.01,Math.min(0.2,(t-letzt)/1000.0)); letzt=t; long alt=t-d.osdMs();
        // ---- Darf die App noch steuern? ----
        if(d.knueppel()>0.25) return sofort("Knüppel am Controller bewegt: du steuerst."+stand(),true);
        if(alt>3000) return sofort("Keine Flugdaten mehr: am Controller übernehmen."+stand(),true);
        if(alt>600){ cx=cy=cz=gier=0; return NULL; }
        if(!d.motoren()) return sofort("Motoren aus."+stand(),true);
        int m=d.modus();
        if(!dran){ if(d.steuert()==1&&m==JOYSTICK){ dran=true; t0=t; } else { String w=d.abweisung(); if(t-t0>(w!=null?1000:3000)) return sofort(w!=null?w:"Drohne nimmt die App-Steuerung nicht an",true); } return NULL; }
        if(d.steuert()!=1) return sofort((d.schalter()?"Schalter am Controller umgelegt: du steuerst.":"Controller hat übernommen.")+stand(),false);
        if(m!=JOYSTICK) return sofort((m==15?"Drohne fliegt von selbst zum Startpunkt.":m==12||m==33?"Drohne landet von selbst.":(m&0x80)!=0?"Drohne hat keinen Kontakt zum Controller.":d.abweisung()!=null?d.abweisung():"Drohne hat den Flugmodus gewechselt.")+stand(),true);
        double vn=d.vNord(), vo=d.vOst(), vh=d.vHoch(), v=Math.sqrt(vn*vn+vo*vo+vh*vh);
        if(bremst>0){ cx=cy=cz=gier=0; if(v<0.3&&t-bremst>400||t-bremst>4000) return fertig(true); return NULL; }
        if(d.akku()<=AKKU_MIN){ bremse("Akku "+d.akku()+" %: angehalten."+stand()+" Bitte zurückfliegen und Akku wechseln",false); return NULL; }
        if(d.sats()<SATS_MIN){ if(ohneGps==0) ohneGps=t; if(t-ohneGps>(prog!=null?400:2000)){ bremse("GPS zu schwach: angehalten."+stand(),false); return NULL; } } else ohneGps=0;
        if(prog!=null) return frei(t,dt,alt/1000.0,vn,vo,vh);
        if(i<weg.size()?!weg.get(i).heim:a.kreis!=null){ double[] b=meter(basis[0],basis[1],d.la(),d.lo()); int noetig=Reserve.noetig(Math.hypot(b[0],b[1]),d.hoehe()); if(d.akku()<=noetig){ bremse("Akku "+d.akku()+" %: reicht nur noch für den Rückweg ("+noetig+" %). Angehalten."+stand()+" Bitte zurückfliegen",false); return NULL; } }
        // ---- Wo bin ich, wohin will ich ----
        if(i>=weg.size()) return a.kreis!=null?kreis(t,dt,alt/1000.0):schluss();
        Ziel z=weg.get(i); double[] p=meter(z.la,z.lo,d.la(),d.lo()); double x=p[0]+vo*alt/1000, y=p[1]+vn*alt/1000, h=d.hoehe()+vh*alt/1000;       // Ort gegen das Ziel, x = Ost, y = Nord
        if(neuesZiel){ neuesZiel=false; if(von==null) von=new double[]{d.la(),d.lo(),d.hoehe()}; double[] q=meter(z.la,z.lo,von[0],von[1]); von=new double[]{q[0],q[1],von[2]-z.h}; still=nah=fotoZeit=kamWarte=0; amBild=verdorben=false; gierSeit=t; if(!z.foto&&!Double.isNaN(z.neigung)&&z.neigung!=kamSoll){ kamSoll=z.neigung; d.kamera(z.neigung); }      // Kameraneigung je Wegpunkt, ohne Foto
            double weit=Math.hypot(von[0],von[1]); frist=t+(long)(1000*(30+3*(weit/Math.min(tempo(),V_PROBE)+Math.abs(von[2])/0.8))); }
        double D=Math.sqrt(von[0]*von[0]+von[1]*von[1]+von[2]*von[2]), dx=-x, dy=-y, dz=z.h-h, e=Math.hypot(dx,dy), rest=Math.sqrt(e*e+dz*dz), flach=Math.hypot(von[0],von[1]);
        if(t>frist){ bremse("Kommt nicht voran, Wind oder Sperre: angehalten."+stand(),false); return NULL; }
        // ---- Blick ----
        boolean zumPunkt=a.poi!=null&&z.nr>=0&&Double.isNaN(z.blick); double[] bp=zumPunkt?meter(d.la(),d.lo(),a.poi[0],a.poi[1]):null; if(zumPunkt&&Math.hypot(bp[0],bp[1])<2) zumPunkt=false;      // fast senkrecht darueber: Richtung unbestimmt
        if(zumPunkt){ double nei=Gimbal.grenz(-Math.toDegrees(Math.atan2(h-a.poi[2],Math.hypot(bp[0],bp[1])))); if(Double.isNaN(kamSoll)||Math.abs(nei-kamSoll)>=1){ kamSoll=nei; d.kamera(nei); } }
        double soll=zumPunkt?Math.toDegrees(Math.atan2(bp[0],bp[1])):!Double.isNaN(z.blick)?z.blick:flach>1.5&&e>1.5?Math.toDegrees(Math.atan2(-von[0],-von[1])):Double.NaN, ge=Double.isNaN(soll)?0:diff(soll,d.kurs()); if(Double.isNaN(soll)||Math.abs(ge)<15) gierSeit=t; else if(t-gierSeit>15000){ bremse("Drohne dreht nicht wie gesteuert: angehalten."+stand(),false); return NULL; }
        // ---- Tempo ----
        double wx,wy,wz;
        if(D<0.5||rest<1){ wx=K*dx; wy=K*dy; wz=K*dz; }
        else { double ux=-von[0]/D, uy=-von[1]/D, uz=-von[2]/D, r=dx*ux+dy*uy+dz*uz, qx=dx-r*ux, qy=dy-r*uy, qz=dz-r*uz, q=Math.sqrt(qx*qx+qy*qy+qz*qz);
            if(q>ABWEG){ bremse("Zu weit vom Weg abgekommen: angehalten."+stand(),false); return NULL; }
            double ve=z.halt?0:durch(z), s=r<0?K*r:Math.min(tempo(),Math.min(Math.sqrt(ve*ve+2*BREMS*r),ve+K*r)); if(uz>0.01) s=Math.min(s,STEIGEN/uz); if(uz<-0.01) s=Math.min(s,SINKEN/-uz);
            if(Double.isNaN(z.blick)&&!zumPunkt&&flach>1.5&&e>1.5) s*=Math.max(0,Math.min(1,(40-Math.abs(ge))/25));                    // erst drehen, dann fliegen
            double k=Math.min(K,q>0?1.5/q:K); wx=ux*s+qx*k; wy=uy*s+qy*k; wz=uz*s+qz*k; }
        if(e<0.15&&Math.abs(dz)<0.15){ wx=wy=wz=0; }
        // ---- Angekommen? ----
        if(z.halt){ boolean rad=!Double.isNaN(a.ruhe)&&d.raedchen(), bereit=kamera(z,rest,v)&&!rad, ruhig=Math.hypot(vn,vo)<0.25&&Math.abs(vh)<0.25, passt=e<0.6&&Math.abs(dz)<0.5&&Math.abs(ge)<(a.schraeg?1.5:6);          // Schraegfotos erst, wenn die Drehung zu Ende ist
            if(rest<1.5){ if(nah==0) nah=t; if(rad) frist=Math.max(frist,t+30000); } else nah=0; if(nah>0&&t-nah>12000) passt=e<1.5&&Math.abs(dz)<1&&Math.abs(ge)<10;     // Boeen: nach 12 s genuegt nah dran
            if(fotoZeit>0){ verdorben|=rad; if(t-fotoZeit>=a.belichtet){ if(!verdorben){ punkt(z); return aus(0,0,0,0,dt); } verdorben=false; fotoZeit=still=kamWarte=0; } }      // waehrend der Belichtung am Raedchen gedreht: Bild wiederholen
            else if(passt&&ruhig&&!bereit){ still=0; if(kamWarte==0||rad) kamWarte=t; if(t-kamWarte>KAM_WARTE){ bremse((Double.isNaN(d.neigung())?"Kamera meldet ihre Neigung nicht":"Kamera erreicht "+Math.round(z.neigung)+"° nicht")+": angehalten."+stand(),false); return NULL; } }
            else if(passt&&ruhig){ if(still==0) still=t; if(t-still>=(z.foto?RUHE:300)){ if(!z.foto) punkt(z); else if(letztesFoto==0||t-letztesFoto>=a.nachFoto){ d.foto(); fotos++; fotoZeit=letztesFoto=t; } } }
            else still=0; }
        else if(rest<Math.max(1.2,v*0.5)) punkt(z);
        double g=Math.abs(ge)<1||fotoZeit>0?0:grenz(KG*ge,a.schraeg&&(rest>1.5||v>1)?GIER/2:GIER);          // waehrend der Belichtung nicht nachdrehen; Oblique dreht unterwegs um 90 Grad: langsam, sonst driftet eine traege Drohne seitlich weg
        if(zm!=null){ double[] q=meter(zb[0],zb[1],d.la(),d.lo()), r=zaunGrenze(q[0]+vo*(alt/1000.0+0.6),q[1]+vn*(alt/1000.0+0.6),wx,wy,false); wx=r[0]; wy=r[1];        // Der Weg ist vor dem Start geprueft; hier nur, falls Wind oder ein spaeter gezeichneter Zaun die Drohne an den Rand bringen
            if(r[2]>0&&v<0.4){ if(zaunSeit==0) zaunSeit=t; if(t-zaunSeit>3000){ bremse("Flugzaun erreicht: angehalten."+stand(),false); return NULL; } } else zaunSeit=0; }
        if(!prueft(t,dt,vn,vo,vh,ge)) return NULL;
        return aus(wx,wy,wz,g,dt); }

    /** Kamera fuehren: beim Foto auf den Bildwinkel, sonst auf den Ruhewinkel. Sie kippt schon im Anflug, damit sie steht, wenn die Drohne steht. Liefert, ob sie bereit fuers Foto ist.
     *  Unterwegs wird nur beim Wechsel befohlen: Wer am Raedchen dreht, behaelt seinen Blick bis zum naechsten Punkt. */
    private boolean kamera(Ziel z,double rest,double v){
        if(Double.isNaN(a.ruhe)) return true; double ist=d.neigung(); boolean foto=z.foto&&!Double.isNaN(z.neigung);
        if(foto&&!amBild) amBild=z.bleibt||rest<1||rest/Math.max(0.5,v)<=Math.abs(z.neigung-(Double.isNaN(ist)?a.ruhe:ist))/Gimbal.TEMPO+KAM_VOR;
        double soll=foto&&amBild?z.neigung:a.ruhe; boolean da=!foto||amBild&&Math.abs(ist-z.neigung)<=KAM_GENAU;
        if(soll!=kamSoll||!da&&rest<1){ kamSoll=soll; d.kamera(soll); } return da; }

    /** Ein Schritt eines freien Programms: Wunsch holen, dann Tempo, Hoehe und Entfernung begrenzen. */
    private float[] frei(long t,double dt,double alt,double vn,double vo,double vh){
        Lage l=lage; double[] p=meter(bezug[0],bezug[1],d.la(),d.lo()); l.t=t; l.dt=dt; l.osd=d.osdMs(); l.rx=p[0]; l.ry=p[1]; l.rh=d.hoehe(); l.x=p[0]+vo*alt; l.y=p[1]+vn*alt; l.h=d.hoehe()+vh*alt; l.kurs=d.kurs(); l.vo=vo; l.vn=vn; l.vh=vh; l.hx=heim[0]; l.hy=heim[1]; l.akku=d.akku(); l.la0=bezug[0]; l.lo0=bezug[1];
        Grenzen g=prog.grenzen(); double weit=Math.hypot(l.x-l.hx,l.y-l.hy); int noetig=Reserve.noetig(weit,l.h);
        if(l.akku<=noetig&&!prog.heimweg()){ bremse("Akku "+l.akku+" %: reicht nur noch für den Rückweg ("+noetig+" %). Angehalten, bitte zurückfliegen",false); return NULL; }
        double[] w; try{ w=prog.schritt(l); }catch(RuntimeException e){ bremse("Fehler im Programm ("+e+"): angehalten",false); return NULL; } if(w==null){ bremse(prog.text(),prog.landen()); return NULL; }
        for(double q:w) if(Double.isNaN(q)||Double.isInfinite(q)){ bremse("Rechenfehler im Programm: angehalten",false); return NULL; }
        double wx=w[0], wy=w[1], wz=w[2], v=Math.hypot(wx,wy), vm=Math.min(V_MAX,geprueft?Math.max(0,g.tempo):Math.min(V_PROBE,g.tempo)); if(v>vm&&v>0){ wx*=vm/v; wy*=vm/v; }
        double gw=Math.min(g.weit,d.drohneWeit()), gh=Math.min(Math.min(grenze(),g.hMax),d.drohneHoch()); int fest=0;       // was die Drohne selbst nicht zulaesst, wird gar nicht erst versucht
        double hoch=gh-0.5-l.h-Math.max(0,l.vh)*0.5, tief=l.h-Math.min(g.hMin,g.hMax-1)-0.4+Math.min(0,l.vh)*0.5;            // Hoehe: vor der Grenze langsamer werden, ausserhalb zurueck
        double wh=wz; wz=Math.min(wz,hoch>0?Math.sqrt(1.2*hoch):Math.max(-SINKEN,hoch)); if(wh>0.1&&wz<wh&&hoch<0.5&&l.vh<0.3*wh) fest=2; wz=Math.max(wz,tief>0?-Math.sqrt(1.2*tief):Math.min(1,-tief));
        // Zaun: Wo kaeme die Drohne mit diesem Wunsch zum Stehen? Liegt das draussen, dann auf den naechsten Punkt am Rand zu und nur so schnell, dass sie dort steht. So gleitet sie am Rand entlang, statt im Bogen hinausgetragen zu werden.
        zaun=false; if(weit>0.1){ double R=gw-3, ux=(l.x-l.hx)/weit, uy=(l.y-l.hy)/weit, va=vo*ux+vn*uy, kx=l.x-l.hx+(va>0?vo*0.6:0), ky=l.y-l.hy+(va>0?vn*0.6:0), kr=Math.hypot(kx,ky), s=Math.hypot(wx,wy), ax=wx, ay=wy;
            if(kr<R){ if(s>0.01){ double hw=s*s/1.4, qx=kx+wx/s*hw, qy=ky+wy/s*hw, q=Math.hypot(qx,qy); if(q>R){ double zx=qx*R/q-kx, zy=qy*R/q-ky, z=Math.hypot(zx,zy), f=z<0.01?0:Math.min(s,Math.sqrt(1.4*z))/z; wx=zx*f; wy=zy*f; } } }
            else if(s>0.05||kr>gw-1){ double raus=wx*ux+wy*uy, darf=Math.max(-2,0.5*(R-kr)); if(raus>darf){ wx+=(darf-raus)*ux; wy+=(darf-raus)*uy; } }       // will das Programm schweben, wird es nicht zurueckgezogen, solange noch 1 m Luft ist
            if(kr>=R||!prog.wartet()&&Math.hypot(wx-ax,wy-ay)>0.05){ double quer=wx*uy-wy*ux, qm=prog.wartet()?Math.sqrt(0.5*Math.max(1,R)):1.2; if(Math.abs(quer)>qm){ double z=quer-Math.signum(quer)*qm; wx-=z*uy; wy+=z*ux; } }       // feste Fluege wollen nicht am Rand entlang: langsam, sonst pendeln sie um den Punkt davor
            double weg=Math.hypot(wx-ax,wy-ay); zaun=weg>0.02; if(weg>0.05&&ax*ux+ay*uy>0.15) fest=1; }
        // Der Rueckweg darf immer heim, auch durch den Zaun.
        boolean amZaun=false; if(zm!=null&&!prog.heimweg()){ double ax=wx, ay=wy; double[] r=zaunGrenze(l.x+vo*0.6,l.y+vn*0.6,wx,wy,prog.wartet()); wx=r[0]; wy=r[1]; double weg=Math.hypot(wx-ax,wy-ay); if(weg>0.02) zaun=true; if(weg>0.05&&r[2]>0){ fest=1; amZaun=true; } }
        if(fest!=0){ randMs=t; rand=fest==1?amZaun?"Flugzaun erreicht":(gw<g.weit?"Nicht freigegeben: nur "+Math.round(gw-3):"Grenze erreicht: "+Math.round(gw))+" m um den Startpunkt":(d.drohneWeit()<1e6&&gh<Math.min(grenze(),g.hMax)?"Nicht freigegeben: nur ":"Grenze erreicht: ")+Math.round(gh)+" m hoch"; } else if(rand!=null&&t-randMs>1000) rand=null;
        // Will ein fester Flug weiter und kommt an der Grenze 5 s lang nicht vom Fleck, ist er zu Ende. Pendeln am Rand zaehlt als Stehen, Entlanggleiten nicht.
        if(fest==0||prog.wartet()) festSeit=0; else if(festSeit==0||Math.hypot(l.x-festX,l.y-festY)>3){ festSeit=t; festX=l.x; festY=l.y; } else if(t-festSeit>FEST){ bremse(fest==1&&amZaun?"Weiter geht es nicht: Flugzaun erreicht. Angehalten":fest==1?"Weiter weg geht es nicht: "+(gw<g.weit?"Drohne nicht freigegeben, nur "+Math.round(gw-3)+" m um den Startpunkt":"höchstens "+Math.round(gw)+" m vom Startpunkt (unter Werte einstellbar)")+". Angehalten":"Höher geht es nicht: "+(gh<g.hMax?"Die Drohne steigt nur bis ":"höchstens ")+Math.round(gh)+" m. Angehalten",false); return NULL; }
        if(!prueft(t,dt,vn,vo,vh,0)) return NULL;
        anf=w.length>4?w[4]:g.beschl; brs=g.bremse; return aus(wx,wy,wz,grenz(w[3],Math.min(60,g.gier)),dt); }

    // ---- Eigener Flugzaun (seit 5.4) ----
    /** Vieleck aus {Breite, Laenge}, null = keiner. Die Automatik bleibt darin; der Handflug ist nicht betroffen. */ static volatile double[][] zaunFeld;
    /** So viel Abstand (m) haelt die Automatik zum Zaun. */ static final double ZAUN_LUFT=3; private double[][] zm; private double[] zb; private long zaunSeit=0;       // zm = Zaun in Metern gegen zb
    static double[][] zaunMeter(double la0,double lo0){ double[][] z=zaunFeld; if(z==null||z.length<3) return null; double[][] r=new double[z.length][]; for(int i=0;i<z.length;i++) r[i]=meter(la0,lo0,z[i][0],z[i][1]); return r; }
    /** Abstand zum Rand in Metern, innen positiv, aussen negativ. n (oder null) bekommt die Richtung nach draussen am naechsten Randstueck. */
    static double zaunAbstand(double[][] z,double x,double y,double[] n){ double best=1e18, ex=0, ey=0; for(int i=0;i<z.length;i++){ double[] a=z[i], b=z[(i+1)%z.length]; double dx=b[0]-a[0], dy=b[1]-a[1], q=dx*dx+dy*dy, t=q==0?0:Math.max(0,Math.min(1,((x-a[0])*dx+(y-a[1])*dy)/q)), px=a[0]+t*dx, py=a[1]+t*dy, e=Math.hypot(px-x,py-y); if(e<best){ best=e; ex=px-x; ey=py-y; } }
        boolean in=Plan.drin(x,y,z); if(n!=null){ double l=Math.hypot(ex,ey); n[0]=l<1e-6?0:ex/l*(in?1:-1); n[1]=l<1e-6?0:ey/l*(in?1:-1); } return in?best:-best; }
    /** Wunsch {Ost, Nord} so begrenzen, dass die Drohne im Zaun bleibt. Auf jedes Randstueck zu nur so schnell, dass sie ZAUN_LUFT davor steht (Bremsen mit 0,7 m/s2, wie beim Umkreis); jedes Stueck begrenzt fuer sich, darum haelt sie auch in Ecken. Draussen sachte zurueck.
     *  x, y = Ort in Metern gegen zb, schon um die Reaktionszeit vorausgerechnet. Liefert {Ost, Nord, 1 = der Zaun haelt die Drohne gerade auf}. */
    private double[] zaunGrenze(double kx,double ky,double wx,double wy,boolean gleiten){ double[] n=new double[2]; double ab=zaunAbstand(zm,kx,ky,n), ax=wx, ay=wy;
        if(ab<=0){ double raus=wx*n[0]+wy*n[1], darf=Math.max(-2,0.5*(ab-ZAUN_LUFT)); if(raus>darf){ wx+=(darf-raus)*n[0]; wy+=(darf-raus)*n[1]; } double quer=wx*n[1]-wy*n[0]; if(Math.abs(quer)>1.2){ double z=quer-Math.signum(quer)*1.2; wx-=z*n[1]; wy+=z*n[0]; } }
        else for(int runde=0;runde<2;runde++) for(int k=0;k<zm.length;k++){ double[] za=zm[k], ze=zm[(k+1)%zm.length]; double dx=ze[0]-za[0], dy=ze[1]-za[1], qq=dx*dx+dy*dy, u=qq==0?0:Math.max(0,Math.min(1,((kx-za[0])*dx+(ky-za[1])*dy)/qq)), ex=za[0]+u*dx-kx, ey=za[1]+u*dy-ky, e=Math.hypot(ex,ey); if(e<1e-6||e>60) continue; ex/=e; ey/=e;
            double raus=wx*ex+wy*ey, luft=e-ZAUN_LUFT, darf=luft>0?Math.sqrt(1.4*luft):Math.max(-2,0.5*luft); if(raus>darf){ wx+=(darf-raus)*ex; wy+=(darf-raus)*ey; } }
        return new double[]{wx,wy,Math.hypot(wx-ax,wy-ay)>0.05&&(ax*n[0]+ay*n[1]>0.15&&ab<ZAUN_LUFT+6||ab<=ZAUN_LUFT+1)?1:0}; }
    /** Liegt der ganze Weg mit ZAUN_LUFT + 1 m Abstand im Zaun? null = ja oder kein Zaun, sonst der Satz fuer den Piloten. Punkte als {Breite, Laenge}; der erste ist der Ort der Drohne. */
    static String zaunPasst(List<double[]> weg){ double[][] z=zaunFeld; if(z==null||z.length<3||weg.isEmpty()) return null; double[] o=weg.get(0), alt=null; double[][] m=zaunMeter(o[0],o[1]); int i=0;
        for(double[] p:weg){ double[] q=meter(o[0],o[1],p[0],p[1]); int n=alt==null?1:(int)Math.max(1,Math.ceil(Math.hypot(q[0]-alt[0],q[1]-alt[1])/2)); for(int k=1;k<=n;k++){ double x=alt==null?q[0]:alt[0]+(q[0]-alt[0])*k/n, y=alt==null?q[1]:alt[1]+(q[1]-alt[1])*k/n; if(zaunAbstand(m,x,y,null)<ZAUN_LUFT+1) return i==0?"Die Drohne steht außerhalb des Flugzauns oder zu dicht an seinem Rand.":"Der Weg verlässt den Flugzaun (vor Punkt "+i+")."; } alt=q; i++; } return null; }

    private double tempo(){ double v=a.tempo; if(i<weg.size()){ Ziel z=weg.get(i); v=z.eigen>0?z.eigen:Math.max(a.tempo,z.tempo); } return Math.min(geprueft?V_MAX:V_PROBE,v); }
    /** Tempo, mit dem ein Punkt ohne Halt durchflogen wird: geradeaus voll, in Ecken langsam. */
    private double durch(Ziel z){ Ziel n=weg.get(i+1); double[] q=meter(z.la,z.lo,n.la,n.lo); double b=Math.hypot(q[0],q[1]), f=Math.hypot(von[0],von[1]); if(b<0.5||f<0.5) return 0.5; double c=-(von[0]*q[0]+von[1]*q[1])/(b*f); return Math.max(0.5,Math.min(a.tempo*Math.max(0,c*c*c*c*Math.signum(c)),Math.sqrt(BREMS*b))); }
    private void punkt(Ziel z){ if(z.nr>=0){ erreicht=z.nr+1; if(fotos>=4&&!sdGewarnt&&sd0>0&&d.sdFrei()>=sd0){ sdGewarnt=true; d.melde("Auf der SD-Karte kommen keine Fotos an!"); } d.neu(); } von=new double[]{z.la,z.lo,z.h}; i++; neuesZiel=true; }
    private float[] schluss(){ int n=a.wp.length; boolean heim=a.ende==1; erreicht=0; bremse("Mission fertig: "+n+" Punkte."+(a.ende==2?" Drohne landet":heim&&a.heim!=null?" Über dem Startpunkt, bitte landen":" Drohne schwebt, Controller steuert"),a.ende==2); return NULL; }

    private float[] kreis(long t,double dt,double alt){
        double[] k=a.kreis, p=meter(k[0],k[1],d.la(),d.lo()); double x=p[0]+d.vOst()*alt, y=p[1]+d.vNord()*alt, r=Math.hypot(x,y), R=k[3], ri=k[4]>0?1:-1; if(r<1||Math.abs(r-R)>ABWEG){ bremse("Zu weit vom Kreis abgekommen: angehalten",false); return NULL; }
        double ux=x/r, uy=y/r, s=Math.min(tempo(),Math.sqrt(ANFAHR*R)*0.8), q=grenz(K*(R-r),1.5), w=Math.toDegrees(Math.atan2(x,y));
        if(!Double.isNaN(winkelAlt)){ winkelSumme+=diff(w,winkelAlt)*ri; int n=(int)(winkelSumme/360); if(n>runden){ runden=n; d.neu(); } } winkelAlt=w;
        double ge=diff(Math.toDegrees(Math.atan2(-x,-y)),d.kurs()), ist=Math.hypot(cx,cy); if(!prueft(t,dt,d.vNord(),d.vOst(),d.vHoch(),0)) return NULL;
        return aus(uy*ri*s+ux*q,-ux*ri*s+uy*q,grenz(K*(Math.min(HOCH_MAX,k[2])-d.hoehe()),1),grenz(Math.toDegrees(ist/R)*ri+KG*ge,60),dt); }

    /** Folgt die Drohne dem, was gesteuert wird? Erst danach gibt es volles Tempo; vertauschte Achsen fallen so nach wenigen Metern auf. */
    private boolean prueft(long t,double dt,double vn,double vo,double vh,double ge){
        double f=dt/(1+dt); if(prog!=null){ double v=dt/(0.5+dt); tx+=(cx-tx)*v; ty+=(cy-ty)*v; tz+=(cz-tz)*v; } else { tx=cx; ty=cy; tz=cz; } double[] c={tx,ty,tz}, m={vo,vn,vh}; for(int k=0;k<3;k++){ cf[k]+=(c[k]-cf[k])*f; mf[k]+=(m[k]-mf[k])*f; }
        double b=Math.hypot(cf[0],cf[1]), l=b<0.01?0:(cf[0]*mf[0]+cf[1]*mf[1])/b, q=b<0.01?0:Math.abs(cf[0]*mf[1]-cf[1]*mf[0])/b;
        if(b>0.7&&(l<(prog!=null?0.4:0.25)*b||q>(prog!=null?0.62:0.7)*b)){ if(schlechtWeg==0) schlechtWeg=t; if(t-schlechtWeg>1500){ bremse("Drohne fliegt nicht in die gesteuerte Richtung: angehalten."+stand(),false); return false; } } else schlechtWeg=0;
        // Wind staerker als die Drohne: Sie treibt ab oder bleibt zurueck, auch im Schweben. Beim Beschleunigen und Bremsen hinkt sie immer nach, dann liegt die Schwelle hoeher. Der Rueckweg darf weiter, solange er vorankommt.
        double ab=Math.hypot(cf[0]-mf[0],cf[1]-mf[1]); if(ab>WIND_AB+Math.hypot(c[0]-cf[0],c[1]-cf[1])&&!(prog!=null&&prog.heimweg()&&l>0.5*b)){ if(windSeit==0) windSeit=t; if(t-windSeit>WIND_MS){ bremse("Wind zu stark: Drohne treibt mit "+Math.round(ab)+" m/s ab, angehalten."+stand()+" Tiefer gehen und heimfliegen",false); return false; } } else windSeit=0;
        if(!geprueft){ if(b>0.7&&l>0.5*b&&q<0.4*b){ if(gutWeg==0) gutWeg=t; if(t-gutWeg>1000) geprueft=true; } else gutWeg=0; }
        if(Math.abs(cf[2])>0.5&&mf[2]*Math.signum(cf[2])<0.2*Math.abs(cf[2])){ if(schlechtHoch==0) schlechtHoch=t; if(t-schlechtHoch>2000){ bremse((cf[2]>0&&d.hoehe()>d.drohneHoch()-2?"Höhengrenze der Drohne erreicht ("+Math.round(d.drohneHoch())+" m): angehalten.":"Drohne steigt oder sinkt nicht wie gesteuert: angehalten.")+stand(),false); return false; } } else schlechtHoch=0;
        if(!Double.isNaN(kursAlt)&&d.osdMs()!=osdAlt){ double r=diff(d.kurs(),kursAlt)/Math.max(0.03,(d.osdMs()-osdAlt)/1000.0), u=Math.min(1,(d.osdMs()-osdAlt)/1000.0); mg+=(r-mg)*u; } if(d.osdMs()!=osdAlt){ kursAlt=d.kurs(); osdAlt=d.osdMs(); }
        gf+=(gier-gf)*f; if(Math.abs(gf)>8&&mg*Math.signum(gf)<0.2*Math.abs(gf)){ if(schlechtGier==0) schlechtGier=t; if(t-schlechtGier>2000){ bremse("Drohne dreht nicht wie gesteuert: angehalten."+stand(),false); return false; } } else schlechtGier=0;
        return true; }

    private final double[] wu=new double[4];
    private static void z(StringBuilder b,String n,double... v){ b.append(",\"").append(n).append("\":["); for(int k=0;k<v.length;k++){ if(k>0) b.append(','); if(Double.isNaN(v[k])||Double.isInfinite(v[k])) b.append("null"); else b.append(Math.round(v[k]*1000)/1000.0); } b.append(']'); }
    /** Innere Werte fuer den Messschrieb, Ost/Nord/hoch: Wunsch vor und Befehl nach der Rampe, geglaettete Soll- und Istwerte, Ziel in Metern. */
    synchronized String innen(){ StringBuilder b=new StringBuilder(300); b.append("{\"fliegt\":").append(fliegt); z(b,"wunsch",wu); z(b,"befehl",cx,cy,cz,gier); if(cf!=null){ z(b,"soll1s",cf); z(b,"ist1s",mf); } b.append(",\"geprueft\":").append(geprueft).append(",\"dran\":").append(dran).append(",\"bremst\":").append(bremst>0).append(",\"nr\":").append(i);
        if(fliegt&&prog==null&&i<weg.size()){ Ziel q=weg.get(i); double[] m=meter(d.la(),d.lo(),q.la,q.lo); z(b,"ziel",m[0],m[1],q.h-d.hoehe(),q.blick); b.append(",\"halt\":").append(q.halt); } if(prog!=null) z(b,"ort",lage.x,lage.y,lage.h,lage.kurs); return b.append('}').toString(); }

    /** Sanft anfahren, auf die Nase umrechnen. */
    private float[] aus(double wx,double wy,double wz,double g,double dt){ wu[0]=wx; wu[1]=wy; wu[2]=wz; wu[3]=g;
        double ax=wx-cx, ay=wy-cy, l=Math.hypot(ax,ay), gr=(prog!=null&&zaun||Math.hypot(wx,wy)<Math.hypot(cx,cy)||prog!=null&&ax*cx+ay*cy<0&&Math.hypot(cx,cy)>0.3?Math.max(brs,prog!=null?anf:0):anf)*dt; if(l>gr){ ax*=gr/l; ay*=gr/l; } cx+=ax; cy+=ay; cz+=grenz(grenzZ(wz)-cz,2*dt); gier+=grenz(g-gier,90*dt);
        if(d.hoehe()>=grenze()+0.5&&cz>0) cz=0; double k=Math.toRadians(d.kurs()), s=Math.sin(k), c=Math.cos(k);
        return new float[]{(float)(cy*c+cx*s),(float)(cx*c-cy*s),(float)cz,(float)gier}; }
    private static double grenzZ(double v){ return Math.max(-SINKEN,Math.min(STEIGEN,v)); }
    static double grenz(double v,double g){ return Math.max(-g,Math.min(g,v)); }
    /** Kuerzester Dreh von b nach a, -180..180. */
    static double diff(double a,double b){ double w=(a-b)%360; if(w>180) w-=360; if(w<-180) w+=360; return w; }
    /** Ort {la,lo} in Metern gegen den Bezug, x = Ost, y = Nord. */
    static double[] meter(double la0,double lo0,double la,double lo){ return new double[]{Math.toRadians(lo-lo0)*6378137*Math.cos(Math.toRadians(la0)),Math.toRadians(la-la0)*6378137}; }
    private static double[] ort(double la0,double lo0,double x,double y){ return new double[]{la0+Math.toDegrees(y/6378137),lo0+Math.toDegrees(x/(6378137*Math.cos(Math.toRadians(la0))))}; }
}
