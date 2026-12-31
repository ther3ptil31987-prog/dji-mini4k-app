package de.mini4k.bruecke;

/** Verfolgung und zielbezogene Kurzvideos. Sagt dem Flieger, wohin die Drohne moechte; Schutzpruefungen und Grenzen liegen dort.
 *  Grundregel: Ohne frisches Bild vom Ziel gibt es kein Tempo. */
final class Verfolger implements Flieger.Programm {
    static final int DREHEN=0, HINTER=1, SEITE=2, VORAUS=3, KREIS=4, HIMMEL=5, WEGFLUG=6, RUNDE=7, SPIRALE=8, BUMERANG=9, KREISFOTOS=10;
    static final String[] NAME={"Nur drehen","Hinterher","Seitlich","Voraus","Umkreisen","Feste Richtung","Wegfliegen","Kreis","Spirale","Bumerang","Kreis mit Fotos"};
    interface Welt { /** Kameraneigung in Grad nach unten */ double neigung(); void foto(); void video(boolean an); void melde(String t); /** Seit wann steht das Livebild, in ms */ default long bildAlter(){ return 0; }
        /** Kamera auf diese Neigung nachfuehren (Grad nach unten), rate = so schnell wandert sie (Grad/s). NaN = stehen lassen. */ default void kamera(double ziel,double rate){}
        /** Kann die App die Kamera gerade fuehren? Sonst rechnet der Verfolger mit fester Neigung. */ default boolean kameraDa(){ return false; } /** Wann die Neigung gemeldet wurde (ms), 0 = unbekannt. */ default long neigungMs(){ return 0; }
        /** Ort dieses Geraets {Breite, Laenge, Genauigkeit in m, Alter in ms} oder null (seit 5.4, fuer "Dem Geraet folgen"). */ default double[] geraet(){ return null; } }

    /** Verstaerkung klein genug fuer rund 1,3 s Gesamtverzoegerung (Bild, Funk, Traegheit): sonst pendelt die Drohne (Test W). */ private static final double KF=0.65, KT=0.6;
    final int art; private final Werte e; private final Welt w; final Zielort ort=new Zielort(); private final Flieger.Grenzen gr=new Flieger.Grenzen();
    /** Nach Zielverlust statt Schweben fliegen (Rueckweg) oder null. */ Flieger.Programm danach; private boolean danachLaeuft=false;
    /** 0 = unbegrenzt, sonst Ende nach so vielen Sekunden (Ablauf-Baustein). */ double dauer=0;
    volatile String tut="", schluss="Verfolgung beendet: Drohne schwebt, Controller steuert"; volatile double abstand=0; volatile int anzeige=Spuren.KEIN; volatile double fortschritt=-1;
    private int zustand=Spuren.VERFOLGT; private long bildMs=0, start=0, verlorenSeit=0, fotoBis=0, fotoAb=0, letztesFoto=0, osdAlt=0; private float bx=0.5f,by=0.5f,bw,bh; private boolean gemessen=false, videoAn=false;
    private double sx,sy,sz,sg; /* geglaetteter Wunsch */ private double aSoll=Double.NaN, r0,h0,a0, gedreht, winkelAlt=Double.NaN, spin=1, kvS=0; private long schnellSeit=0; private double suchSumme=0, suchRi=1, letztKurs=Double.NaN, kursRate=0; private int fotos=0; private double haltH=Double.NaN,haltX,haltY;

    Verfolger(int art,Werte e,Welt w,int zielArt){ this.art=art; this.e=e; this.w=w; ort.neuesZiel(zielArt,zielArt>=0&&zielArt<4?Fund.HOCH[zielArt]:0); }
    /** Abstand allein aus der Bildhoehe und wie schnell er schrumpft: unabhaengig von Groessen- und Hoehenfehlern sagt das, wann das Ziel unten aus dem Bild rutscht. */
    double rBild=0, naht=0; boolean weicht=false; private double rwRoh=0; private long rwMs=0;
    // ---- Kamera nachfuehren ----
    /** Tiefster Blick, mit dem geplant wird, wenn die Kamera folgt: Steiler nach unten wird das Drehen zum Ziel hin unruhig. */ private static final double STEIL=70, UNTER=66;
    private static final double BODEN=0.7; double elM=Double.NaN, el0=Double.NaN; private double kamSoll=Double.NaN, kamRate=0, nei0=0; private long elMs=0; /** Sollneigung fuer Anzeige und Messschrieb, NaN = Kamera steht. */ volatile double kamera=Double.NaN;
    private boolean folgtKamera(){ return e.an("kamerafolgt")&&w.kameraDa(); }
    private static double winkel(double tief,double weit){ return Math.toDegrees(Math.atan2(tief,Math.max(0.3,weit))); }
    /** Haelt das Ziel auf der gewuenschten Bildhoehe. Grundlage ist der gemessene Blickwinkel zum Ziel, fortgeschrieben um das, was sich seit dem Bild bewegt hat; stimmt die Entfernung nicht genau, kuerzt sich das heraus.
     *  Ist das Ziel weg, schaut die Kamera dorthin, wo es jetzt sein muesste. Ohne Anhaltspunkt und waehrend eines Fotos steht sie. */
    private void fuehre(Flieger.Lage l,double now,boolean foto,boolean rundum){ double H=ort.groesse>0?ort.groesse:1, soll=Double.NaN, rate=0; boolean frisch=zustand==Spuren.VERFOLGT&&!Double.isNaN(elM)&&l.t-elMs<700, ortDa=ort.da&&gemessen; if(!foto){
            if(ortDa&&(frisch||zustand!=Spuren.UNSICHER&&lebt(l.t)&&l.t-elMs<8000)){ double vor=0.12; double[] z=frisch?ort.bei(now+vor):vermutet(now+vor); double tief=l.h+l.vh*vor-H/2, dx=l.x+l.vo*vor-z[0], dy=l.y+l.vn*vor-z[1], r=Math.max(0.5,Math.hypot(dx,dy)), vx=frisch?z[2]:ort.vx, vy=frisch?z[3]:ort.vy, rr=(dx*(l.vo-vx)+dy*(l.vn-vy))/r;
                soll=elM+Flieger.grenz(winkel(tief,r)-el0,frisch?25:80); rate=Flieger.grenz(Math.toDegrees((r*l.vh-tief*rr)/(r*r+tief*tief)),20); if(!frisch) soll=Math.min(soll,82); }
            else if(frisch) soll=elM;
            else if(rundum) soll=passendeNeigung(Math.max(e.g("abstand"),1.2*l.h),l.h,H); }
        if(Double.isNaN(soll)){ kamSoll=Double.NaN; kamRate=0; kamera=Double.NaN; w.kamera(Double.NaN,0); return; }
        soll-=Math.toDegrees(Math.atan(e.g("bildy")/50*ort.ty())); if(Double.isNaN(kamSoll)) kamSoll=soll; kamRate+=(rate-kamRate)*Math.min(1,l.dt/0.3); kamSoll+=kamRate*l.dt; kamSoll+=(soll-kamSoll)*Math.min(1,l.dt/(0.12+0.25*e.g("sanft")/100)); kamSoll=Math.max(-Gimbal.OBEN,Math.min(88,kamSoll));
        kamera=kamSoll; w.kamera(kamSoll,kamRate); }

    boolean kurzvideo(){ return art>=WEGFLUG; }
    public Flieger.Grenzen grenzen(){ if(danachLaeuft) return danach.grenzen(); gr.tempo=Math.max(kurzvideo()?e.g("kvtempo"):0,e.g("tempo")); gr.beschl=e.g("beschl"); gr.bremse=e.g("bremse"); gr.gier=e.g("gier"); gr.hMin=e.g("minhoehe"); gr.hMax=e.g("maxhoehe"); gr.weit=e.g("weit"); return gr; }
    /** An der Entfernungs- oder Hoehengrenze auf das Ziel warten; Kurzvideos und der Rueckweg kaemen nie an. */ public boolean wartet(){ return !danachLaeuft&&!kurzvideo(); }
    public String text(){ return danachLaeuft?danach.text():schluss; } public boolean landen(){ return false; }

    /** Anderes Ziel angetippt: Ort neu schaetzen. */
    synchronized void neuesZiel(int zielArt){ ort.neuesZiel(zielArt,zielArt>=0&&zielArt<4?Fund.HOCH[zielArt]:0); aSoll=Double.NaN; gemessen=false; }
    /** Aus der Bildauswertung: Zustand des Ziels und bei VERFOLGT der gemessene Rahmen. t = Ankunft des Bildes in der App. */
    synchronized void bild(long t,int zustand,float x,float y,float bw,float bh){ this.zustand=zustand; if(zustand!=Spuren.VERFOLGT||t<=bildMs) return; bildMs=t; bx=x; by=y; this.bw=bw; this.bh=bh; ort.tx=Math.tan(Math.toRadians(e.g("bildwinkel")/2)); double s=e.g("sanft")/100, u=(ort.art==Fund.PERSON||ort.art==Fund.TIER?1.7:2.1)*(1.2-0.5*s);
        double[] o=ort.zu((t-e.g("verzug"))/1000.0), on=ort.zu((t-e.g("verzug"))/1000.0-ort.nach); if(o!=null){ double ab=Math.toRadians(o[5])+Math.atan((y-0.5)*2*ort.ty()); if(ab>0.03){ double rw=Math.min(120,Math.max(0.3,o[3]-0.8)/Math.tan(Math.min(1.5,ab))), dt=(t-rwMs)/1000.0; if(rwMs>0&&dt<0.8&&dt>0.02){ double v=(rwRoh-rw)/dt, k=Math.min(1,dt/0.4); rBild+=(rw-rBild)*Math.min(1,dt/0.15); naht+=(Math.max(-12,Math.min(12,v))-naht)*k; } else { rBild=rw; naht=0; } rwRoh=rw; rwMs=t; } else rwMs=0; }
        if(ort.messe((t-e.g("verzug"))/1000.0,x,y,bw,bh,u)) gemessen=true;
        if(on!=null){ float m=y, hoch=erwarteteHoehe(t); if(hoch>bh&&y+bh/2>0.985f&&y-bh/2>0.015f) m=y-bh/2+hoch/2; else if(hoch>bh&&y-bh/2<0.015f&&y+bh/2<0.985f) m=y+bh/2-hoch/2;       // angeschnitten: die Mitte liegt ausserhalb des Gesehenen
            double n=Math.toRadians(on[5]), vq=(Math.max(-0.2,Math.min(1.2,m))-0.5)*2*ort.ty(); elM=Math.toDegrees(Math.atan2(Math.sin(n)+vq*Math.cos(n),Math.hypot(Math.cos(n)-vq*Math.sin(n),(x-0.5)*2*ort.tx))); elMs=t;       // steht das Ziel seitlich, dreht die Drohne gleich dorthin: Es zaehlt der Blickwinkel, der danach gilt
             el0=ort.da?winkel(on[3]-(ort.groesse>0?ort.groesse:1)/2,Math.hypot(on[1]-ort.x,on[2]-ort.y)):Double.NaN; } }

    public synchronized double[] schritt(Flieger.Lage l){
        if(danachLaeuft) return danach.schritt(l);
        if(start==0){ start=l.t; if(bildMs==0) bildMs=l.t; haltH=l.h; haltX=l.x; haltY=l.y; }
        if(l.osd!=osdAlt){ if(osdAlt>0&&!Double.isNaN(letztKurs)) kursRate+=0.5*(Flieger.diff(l.kurs,letztKurs)/Math.max(0.03,(l.osd-osdAlt)/1000.0)-kursRate); letztKurs=l.kurs; osdAlt=l.osd; ort.flugdaten(l.osd/1000.0,l.rx,l.ry,l.rh,l.kurs,w.neigung()); }
        long nm=w.neigungMs(); if(nm>0) ort.kamera(nm/1000.0,w.neigung());
        double now=l.t/1000.0, kurs=l.kurs+kursRate*Math.min(0.3,(l.t-l.osd)/1000.0); long alter=l.t-bildMs; boolean fotoPause=l.t<fotoBis; final boolean kf=folgtKamera();
        if(dauer>0&&l.t-start>dauer*1000){ gelungen=true; schluss=NAME[art]+" beendet"; return ende(); }
        // ---- Ziel weg, Bild steht: bremsen, schweben ----
        double zu=Math.max(0,Math.min(1,(alter-270)/310.0)), mut=zustand==Spuren.VERFOLGT&&ort.da&&gemessen?1-zu*zu:0;       // ein, zwei ausgelassene Funde stoeren nicht, spaetestens 0,62 s nach dem letzten Bild ist das Tempo null
        if(mut<=0){
            if(verlorenSeit==0){ verlorenSeit=l.t; suchSumme=0; double[] z=ort.bei(now); double rel=(z[2]-l.vo)*Math.cos(Math.toRadians(kurs))-(z[3]-l.vn)*Math.sin(Math.toRadians(kurs)); suchRi=Math.abs(bx-0.5)>0.15?Math.signum(bx-0.5):rel>=0?1:-1; }
            long weg=l.t-verlorenSeit; if(kf) fuehre(l,now,fotoPause,suchSumme>0); boolean stellt=kf&&!fotoPause&&zustand==Spuren.VERFOLGT&&!gemessen&&l.t-elMs<700; anzeige=fotoPause?Spuren.VERFOLGT:zustand==Spuren.VERFOLGT?Spuren.SUCHT:zustand; tut=fotoPause?"wartet aufs Bild (Foto)":"schwebt"; if(!fotoPause&&zustand==Spuren.VERFOLGT&&weg>500) tut=stellt?"richtet die Kamera aus":"schwebt, kein Bild";
            sx=sy=sz=0; double g=0; if(fotoPause) return new double[]{0,0,0,0};
            if(kurzvideo()&&l.t-start>(art==KREISFOTOS?280000:180000)){ schluss=NAME[art]+" abgebrochen: Ziel zu oft verloren"; return ende(); }
            if(kurzvideo()&&weg>6000){ schluss=NAME[art]+" abgebrochen: Ziel nicht mehr zu sehen"; return ende(); }
            if(weg>e.g("suchzeit")*1000&&!(e.g("verlust")==1&&suchSumme>0&&suchSumme<380&&zustand!=Spuren.UNSICHER&&lebt(l.t)&&weg<25000)){ /* einen angefangenen Rundumblick noch zu Ende drehen */ schluss="Ziel verloren: Drohne schwebt, Controller steuert"; if(e.g("verlust")>1.5&&danach!=null){ w.melde("Ziel verloren: fliegt denselben Weg zurück"); if(videoAn){ videoAn=false; w.video(false); } danachLaeuft=true; anzeige=Spuren.VERLOREN; tut="fliegt zurück"; return new double[]{0,0,0,0}; } return ende(); }
            // Ziel unter der Drohne durch oder seitlich hinaus: auf der Stelle dorthin drehen, wo es jetzt sein muesste, danach rundum schauen
            boolean hin=false, drunter=false; if(ort.da&&gemessen&&weg<7000&&zustand!=Spuren.UNSICHER&&lebt(l.t)){ double[] z=vermutet(now); double ax=z[0]-l.x, ay=z[1]-l.y; if(Math.hypot(ax,ay)<=2.5) drunter=weg<5000; else { double ge=Flieger.diff(Math.toDegrees(Math.atan2(ax,ay)),kurs+kursRate*0.25); if(Math.abs(ge)>12&&suchSumme==0){ g=Flieger.grenz(1.2*ge,gr.gier); suchRi=Math.signum(ge); hin=true; tut="dreht zum Ziel"; } } }
            if(!hin&&!drunter&&e.g("verlust")==1&&weg>2000&&zustand!=Spuren.UNSICHER&&lebt(l.t)&&suchSumme<380){ g=25*suchRi; suchSumme+=25*l.dt; tut="schaut sich um"; }
            sg+=(g-sg)*Math.min(1,l.dt/0.2); return new double[]{0,0,0,sg}; }
        if(verlorenSeit>0){ if(l.t-verlorenSeit>1000){ aSoll=Double.NaN; haltH=l.h; haltX=l.x; haltY=l.y; } verlorenSeit=0; }
        anzeige=Spuren.VERFOLGT; if(kf) fuehre(l,now,fotoPause,false);
        // ---- Lage zum Ziel ----
        double[] z=ort.bei(now+0.25); double dx=l.x+l.vo*0.25-z[0], dy=l.y+l.vn*0.25-z[1], r=Math.max(0.1,Math.hypot(dx,dy)), ux=dx/r, uy=dy/r, a=Math.toDegrees(Math.atan2(dx,dy)), tv=Math.hypot(z[2],z[3]), H=ort.groesse>0?ort.groesse:1; abstand=r;
        tvRuhig+=(tv-tvRuhig)*Math.min(1,l.dt/(tv>tvRuhig?2:6)); double s=e.g("sanft")/100, tempo=grenzen().tempo, kr=KF*(0.62-0.2*s), R=e.g("abstand"), hs=e.g("hoehe"), halb=Math.toDegrees(Math.atan(ort.ty())), nei=w.neigung(), unt=kf?UNTER:nei+0.8*halb; final boolean rutscht=kf||nei+halb<80;       // unt = steilster Blick, bei dem das Ziel sicher im Bild bleibt
        if(Double.isNaN(aSoll)){ aSoll=a; r0=r; h0=l.h; a0=a; nei0=kf?winkel(l.h-H/2,r):nei; winkelAlt=a; gedreht=0; kvS=0; spin=e.an("kreisrichtung")?1:-1; }
        double folge=Math.max(0,Math.min(1,(tv-0.25)/0.35)), fx=z[2]*folge, fy=z[3]*folge; if(tv>0.7){ if(schnellSeit==0) schnellSeit=l.t; } else if(tv<0.45) schnellSeit=0; boolean unterwegs=schnellSeit>0&&l.t-schnellSeit>800; double zk=Math.toDegrees(Math.atan2(z[2],z[3]));
        if(!kf) nei0=nei; gedreht+=Flieger.diff(a,winkelAlt)*spin; winkelAlt=a; double vt=0, kt=e.g("kvtempo"), weite=e.g("kvweite"); boolean still=false; double hz=0;
        switch(art){
            case DREHEN: still=true; break;
            case HINTER: if(unterwegs) dreh(zk+180,l.dt,25); break;
            case SEITE: if(unterwegs) dreh(zk+(e.an("seite")?90:-90),l.dt,25); break;
            case VORAUS: if(unterwegs) dreh(zk,l.dt,25); break;
            case HIMMEL: dreh(e.g("himmel"),l.dt,25); break;
            case KREIS: aSoll=a; vt=spin*Math.min(e.g("kreistempo"),Math.max(0.3,0.9*tempo-Math.hypot(fx,fy))); break;
            case RUNDE: aSoll=a; hs=h0; R=r0; { double n=360*e.g("kvrunden"); fortschritt=gedreht/n; if(gedreht>=n) return fertig(); vt=spin*Math.min(kt,Math.max(0.5,Math.toRadians(n-gedreht)*r*0.6)); } break;
            case KREISFOTOS: { aSoll=a; hs=h0; R=r0; int n=(int)e.g("kreisfotos"); fortschritt=fotos/(double)n; double rest=fotos*360.0/n-gedreht; if(fotos>=n) return fertig(); boolean steht=Math.hypot(l.vo-fx,l.vn-fy)<0.35&&Math.abs(l.vh)<0.3; if(rest<1.5&&steht&&Math.abs(bx-0.5)<0.25){ fotos++; foto(l.t); return new double[]{0,0,0,0}; } vt=rest<1?0:spin*Math.min(kt,Math.toRadians(rest)*r*0.7); } break;
            case WEGFLUG: { kvS=Math.min(weite,kvS+kt*l.dt*Math.min(1,Math.max(0,1.6-0.3*Math.abs(r0+kvS-r)))); fortschritt=(r-r0)/weite; if(r-r0>weite-1) return fertig(); R=r0+kvS; double st=Math.max(0,Math.min(1.2,Math.tan(Math.toRadians(Math.max(0,Math.min(50,nei0)))))); hs=Math.min(e.g("maxhoehe")-1,h0+(r-r0)*st); hz=st*Math.max(0,(l.vo-fx)*ux+(l.vn-fy)*uy); aSoll=a0; } break;
            case SPIRALE: { double n=360*e.g("kvrunden"), f=Math.max(0,Math.min(1,gedreht/n)); fortschritt=f; if(gedreht>=n) return fertig(); aSoll=a; R=r0+weite*f; hs=Math.min(e.g("maxhoehe")-1,h0+weite*f*Math.tan(Math.toRadians(Math.max(0,Math.min(45,nei0))))); vt=spin*kt; } break;
            case BUMERANG: { double f=Math.max(0,Math.min(1,gedreht/360)), k=(1-Math.cos(2*Math.PI*f))/2; fortschritt=f; if(gedreht>=360) return fertig(); aSoll=a; R=r0+weite*k; hs=Math.min(e.g("maxhoehe")-1,h0+weite*k*Math.tan(Math.toRadians(Math.max(0,Math.min(45,nei0))))); vt=spin*Math.min(kt,Math.max(0.5,Math.toRadians(360-gedreht)*r*0.6)); } break; }
        // ---- Bei fester Kameraneigung nur so nah oder weit, dass das Ziel im Bild bleibt. Folgt die Kamera, gilt der eingestellte Abstand, nur nicht fast senkrecht ueber dem Ziel ----
        double hz2=Math.max(0.3,l.h-H/2); if(!still){ if(!kf&&e.an("bildfuehrt")&&!kurzvideo()&&nei>6) R=hz2/Math.tan(Math.toRadians(Math.max(3,Math.min(85,nei+Math.toDegrees(Math.atan(e.g("bildy")/50*ort.ty())))))); double nah=hz2/Math.tan(Math.toRadians(kf?STEIL:Math.min(86,nei+0.72*halb))), un=nei-0.72*halb, fern=!kf&&un>1.5?hz2/Math.tan(Math.toRadians(un)):1e9; R=Math.max(nah,Math.min(fern,R));
            if(!kurzvideo()&&e.an("tempoabstand")&&rutscht){ double v=Math.min(tempo,tvRuhig); R=Math.max(R,Math.min(fern,hz2/Math.tan(Math.toRadians(unt))+0.5+1.1*v+v*v/6)); } }       // Anhalteweg: bleibt das Ziel ploetzlich stehen, darf es nicht unter der Drohne verschwinden
        double hSoll=still?haltH:hs, wz=still?0:0.7*(hSoll-l.h)+hz; if(!still) wz=Flieger.grenz(wz,kurzvideo()?1.8:1.2+0.5*(1-s));
        // ---- Tempo: Ziel mitnehmen + Abstand + Winkel ----
        double fehl=R-r, vr=kr*fehl, vb=Math.sqrt(2*0.6*Math.abs(fehl)); vr=Flieger.grenz(vr,Math.min(vb,Math.max(1.5,tempo*0.6))); if(art!=KREIS&&art!=RUNDE&&art!=SPIRALE&&art!=BUMERANG&&art!=KREISFOTOS){ double dw=Flieger.diff(aSoll,a); vt=Flieger.grenz(KT*0.55*Math.toRadians(dw)*r,Math.max(1,tempo*0.7))*Math.max(0,Math.min(1,(2.4-r/Math.max(1,R))/0.8)); }       // weit zurueckgefallen: erst aufholen, dann den Winkel einnehmen
        double wx=0, wy=0; if(!still){ double vq=Math.hypot(vr,vt), rest=Math.max(1,tempo); if(vq>rest){ vr*=rest/vq; vt*=rest/vq; } wx=fx+vr*ux; wy=fy+vr*uy; double v=Math.hypot(wx,wy); if(v>tempo){ wx*=tempo/v; wy*=tempo/v; vt=0; }       // Reicht das Tempo nicht fuer alles: erst mithalten und Abstand, was uebrig ist fuer den Winkel
            double q=wx*uy-wy*ux, u2=tempo*tempo-wx*wx-wy*wy, wu=Math.sqrt(Math.max(0,q*q+u2)); vt=Math.max(-q-wu,Math.min(-q+wu,vt)); wx+=vt*uy; wy-=vt*ux;
            if(!kurzvideo()&&e.an("tempoabstand")&&rutscht){ double rand=hz2/Math.tan(Math.toRadians(unt)), luft=0.92*r-rand-0.5, vm=luft<=0?0:-2.4+Math.sqrt(5.8+4.6*luft), zu2=-(wx*ux+wy*uy); if(zu2>vm){ wx+=(zu2-vm)*ux; wy+=(zu2-vm)*uy; } } }       // nie schneller aufs Ziel zu, als sich noch anhalten laesst, bevor es unten aus dem Bild rutscht
        else { double hx=haltX-l.x, hy=haltY-l.y, h=Math.hypot(hx,hy); if(h>0.7){ double k=Math.min(0.8,0.5*(h-0.7))/h; wx=hx*k; wy=hy*k; } if(Math.abs(haltH-l.h)>0.6) wz=Flieger.grenz(0.5*(haltH-l.h),0.5); }
        // Kommt das Ziel auf die Drohne zu, rutscht es unten aus dem Bild: dann zuegig mit zurueck, auch schneller als eingestellt
        boolean eng=false; if(!still&&rutscht){ double rand=hz2/Math.tan(Math.toRadians(unt)), zr=z[2]*ux+z[3]*uy; double weg=zr-(l.vo*ux+l.vn*uy);       // so schnell schrumpft der Abstand (Ziel bleibt ploetzlich stehen)
            double rr=r, va=l.vo*ux+l.vn*uy; if(rwMs>0&&l.t-rwMs<800&&rBild<3*rand&&naht>0.8){ weg=Math.max(weg,naht); rr=Math.min(r,rBild-naht*((l.t-rwMs)/1000.0+0.25)); }
            zr=Math.max(zr,Math.min(weg,8)+va);
            double luft=rr-rand-0.5, tief=Math.max(zr>0.3?Flieger.grenz((2.2*zr-luft)/(1.1*zr+0.5),1):0,weg>0.4?Flieger.grenz(weg+weg*weg/4-luft,1):0);       // gleitend statt schlagartig, sonst pendelt die Drohne zwischen Annaehern und Ausweichen
            if(tief>0){ double raus=wx*ux+wy*uy, soll=zr+Math.min(2,0.8*Math.max(0,-luft)+0.3); if(raus<soll){ soll=raus+(soll-raus)*tief; double gm=Math.min(Flieger.V_MAX,Math.max(tempo,5)), quer=wx*uy-wy*ux, qm=Math.sqrt(Math.max(0,gm*gm-soll*soll)); soll=Math.min(soll,gm); quer=Flieger.grenz(quer,qm); wx=soll*ux+quer*uy; wy=soll*uy-quer*ux; gr.tempo=gm; if(tief>0.5){ gr.bremse=3; eng=true; } } } }
        // ---- Glaetten und bei alterndem Bild ausblenden ----
        double f=l.dt/(l.dt+(eng?0.05:0.08+0.5*s)); sx+=(wx-sx)*f; sy+=(wy-sy)*f; sz+=(wz-sz)*Math.min(1,l.dt/0.3); wx=sx*mut; wy=sy*mut; wz=sz*mut;
        // ---- Mindestabstand (Luftlinie): Annaeherung begrenzen, notfalls zurueck und nach oben ----
        weicht=eng; double ac=eng||(z[2]*ux+z[3]*uy>0.8&&wx*ux+wy*uy>0.5)?2.5:gr.beschl; if(!still){ double mind=e.g("minabstand"), ho=Math.max(0,l.h-H), rs=ort.rGroesse>0?Math.min(r,Math.max(ort.rGroesse,0.5*r)):r;      // rs: vorsichtiger der beiden Abstaende
            double zr=z[2]*ux+z[3]*uy, sicher=ho>=mind+0.5?0:Math.sqrt(Math.max(0,mind*mind-Math.min(ho,mind)*Math.min(ho,mind)))+0.8+0.06*rs+(ort.art==Fund.AUTO?2.2:0.4), luft=rs-sicher;
            if(sicher>0){ double raus=wx*ux+wy*uy, noetig=luft>0?(zr>0?zr*Math.max(0,Math.min(1,(5-luft)/3)):zr)-Math.sqrt(1.1*Math.max(0,luft+Math.min(0,zr)*0.6)):Math.max(0,zr)+Math.min(3,0.6-luft); if(raus<noetig){ double plus=noetig-raus; wx+=plus*ux; wy+=plus*uy; double q=Math.hypot(wx,wy), gm=Math.min(Flieger.V_MAX,Math.max(tempo,5)); if(q>gm){ wx*=gm/q; wy*=gm/q; } sx=wx; sy=wy; ac=2.5; if(luft<0.5) { tut="weicht aus"; gr.tempo=gm; } }
                if(luft<Math.max(0,zr+l.vo*-ux+l.vn*-uy)*1.2-0.2||luft<-0.5){ wz=Math.max(wz,1.8); sz=wz; } }
            else { double unten=mind+0.6+H; if(l.h-0.3<unten&&r<mind+3) wz=Math.max(wz,0); }
            // Kommt das Ziel schneller naeher, als die Drohne zurueckkann (an der Entfernungsgrenze gar nicht), bleibt nur nach oben, und zwar rechtzeitig. BODEN = so viel hoeher als der Startpunkt kann das Ziel stehen
            double zu3=zr-(l.vo*ux+l.vn*uy), hub=mind+BODEN-ho; if(hub>0&&zu3>0.4){ double eng3=Math.sqrt(Math.max(0,mind*mind-Math.max(0,ho-BODEN)*Math.max(0,ho-BODEN))); if(rs-eng3-0.5<zu3*(hub/1.5+0.7)){ wz=Math.max(wz,1.8); sz=wz; tut="weicht aus"; } } }              // ueber dem Ziel nie in den Schutzbereich hinuntersinken
        // ---- Blick ----
        double g=0; if(r>1.2){ double pe=Math.toDegrees(Math.atan2(-dx,-dy)), bl=pe-Math.toDegrees(Math.atan(e.g("bildx")/50*ort.tx)), ge=Flieger.diff(bl,kurs+kursRate*0.25), rvx=z[2]-l.vo, rvy=z[3]-l.vn, om=Math.toDegrees((rvx*-uy-rvy*-ux)/r), k=1.25-0.4*s; ge*=Math.min(1,Math.abs(ge)/3); g=Flieger.grenz(k*ge+0.8*om*Math.min(1,r/3),gr.gier)*mut; } sg+=(g-sg)*Math.min(1,l.dt/(0.05+0.12*s)); g=sg;
        // ---- Aufnahmen von selbst ----
        if(e.an("autovideo")&&!videoAn&&l.t-start>1500){ videoAn=true; w.video(true); }
        if(e.an("autofoto")&&!videoAn&&!kurzvideo()&&l.t-letztesFoto>e.g("fototakt")*1000&&l.t-start>3000&&imBild()){ foto(l.t); }
        beschreibe(wx,wy,wz,g,kurs,luftText()); return new double[]{wx,wy,wz,g,ac}; }

    private double tvRuhig=0; private volatile long bildLebt=0; private boolean lebt(long t){ return t-bildLebt<600; }
    /** Es kommt ein bewegtes Bild an, gleich ob das Ziel darauf zu sehen ist. */
    void lebenszeichen(long t){ bildLebt=t; }
    /** Wo das Ziel nach dem Verlust sein muesste: bis 9 s geradeaus weitergedacht. Nur zum Drehen und Wiedererkennen, nie zum Fliegen. */
    synchronized double[] vermutet(double t){ double d=Math.max(0,Math.min(9,t-ort.zeit())); return new double[]{ort.x+ort.vx*d,ort.y+ort.vy*d}; }
    /** Erwarteter Bildort des Ziels zum Zeitpunkt t (Ankunft in ms): {x,y} oder null, wenn unbekannt oder nicht im Blickfeld. */
    /** Erwartete Bildhoehe des Ziels, 0 = unbekannt. */ synchronized float erwarteteHoehe(long t){ if(!ort.da||!gemessen||ort.groesse<0.2) return 0; double z=(t-e.g("verzug"))/1000.0; double[] o=ort.zu(z), p=vermutet(z); if(o==null) return 0; double r=Math.max(0.5,Math.hypot(p[0]-o[1],p[1]-o[2])), fuss=Math.atan2(o[3],r), kopf=Math.atan2(o[3]-ort.groesse,r), n=Math.toRadians(o[5]);       // von schraeg oben wirkt es kuerzer
        double hoch=Math.abs(fuss-n)<0.6&&Math.abs(kopf-n)<0.6?Math.tan(fuss-n)-Math.tan(kopf-n):2*Math.tan((fuss-kopf)/2); return (float)Math.min(hoch,ort.groesse/2)/(float)(2*ort.ty()); }
    synchronized float[] erwartet(long t){ if(!ort.da||!gemessen) return null; double z=(t-e.g("verzug"))/1000.0; double[] o=ort.zu(z), p=vermutet(z); if(o==null) return null; double[] b=ort.bild(o,p[0],p[1],ort.groesse/2); if(z-ort.zeit()>4&&(Double.isNaN(b[0])||Math.abs(b[0]-0.5)>0.5||Math.abs(b[1]-0.5)>0.5)) return new float[]{0.5f,0.5f}; return Double.isNaN(b[0])?new float[]{-9,-9}:new float[]{(float)b[0],(float)b[1]}; }
    private String luftText(){ return tut.equals("weicht aus")?tut:null; }
    /** Ziel gut im Bild: nahe der gewuenschten Stelle, ganz zu sehen, gross genug. */
    boolean imBild(){ return Math.abs(bx-0.5-e.g("bildx")/100)<0.14&&by-bh/2>0.03&&by+bh/2<0.97&&bh>0.08; }
    private void foto(long t){ letztesFoto=fotoAb=t; fotoBis=t+2800; w.foto(); }
    /** wahr, wenn das Programm wie vorgesehen zu Ende kam und nicht am verlorenen Ziel */ volatile boolean gelungen=false; private double[] fertig(){ gelungen=true; schluss=NAME[art]+" fertig: Drohne schwebt, Controller steuert"; return ende(); }
    private double[] ende(){ anzeige=Spuren.VERLOREN; if(videoAn){ videoAn=false; w.video(false); } return null; }
    /** Wird die Verfolgung von aussen beendet, laeuft ein selbst gestartetes Video sonst weiter. */
    synchronized void aus(){ if(videoAn){ videoAn=false; w.video(false); } }
    /** Sollwinkel weich nachfuehren. Bei fast 180 Grad die Seite behalten, statt hin und her zu springen. */
    private double seite=0; private void dreh(double ziel,double dt,double rate){ double d=Flieger.diff(ziel,aSoll); if(Math.abs(d)>150){ if(seite==0) seite=Math.signum(d); d=Math.abs(d)*seite; } else seite=0; aSoll+=Flieger.grenz(d,rate*dt); }
    private void beschreibe(double wx,double wy,double wz,double g,double kurs,String vorrang){ double k=Math.toRadians(kurs), vor=wy*Math.cos(k)+wx*Math.sin(k), re=wx*Math.cos(k)-wy*Math.sin(k); StringBuilder b=new StringBuilder(); if(vorrang!=null) b.append(vorrang).append(", ");
        if(Math.hypot(vor,re)>0.3){ if(Math.abs(vor)>=Math.abs(re)) b.append(vor>0?"vor":"zurück"); else b.append(re>0?"nach rechts":"nach links"); b.append(String.format(java.util.Locale.GERMANY," %.1f m/s",Math.hypot(vor,re))); } if(wz>0.3) b.append(b.length()>0?", ":"").append("steigt"); if(wz<-0.3) b.append(b.length()>0?", ":"").append("sinkt"); if(Math.abs(g)>4) b.append(b.length()>0?", ":"").append(g>0?"dreht rechts":"dreht links"); tut=b.length()==0?"hält die Stelle":b.toString(); }
    /** Zu Abstand und Hoehe passende Kameraneigung. */
    static double passendeNeigung(double abstand,double hoehe,double groesse){ return Math.toDegrees(Math.atan2(Math.max(0,hoehe-groesse/2),abstand)); }
}
