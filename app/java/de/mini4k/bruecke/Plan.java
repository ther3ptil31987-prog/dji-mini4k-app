package de.mini4k.bruecke;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Rechnet aus Kartenpunkten und Reglern eine Mission. Ohne Android, damit es am PC pruefbar ist.
 *  Koordinaten {Breite, Laenge} in Grad; intern Meter um einen Bezugspunkt, x = Ost, y = Nord. */
final class Plan {
    static final int FLAECHE=0, GEBAEUDE=1, KREIS=2, PUNKTE=3, KORRIDOR=4, FASSADE=5, MAX_WP=Flieger.MAX;
    static final String[] NAME={"Fläche","Gebäude","Kreis","Punkte","Korridor","Fassade"};
    /** Bildbreite und -hoehe am Boden je Meter Flughoehe: 83 Grad Diagonale, 4:3, 4000 Pixel breit. */
    static final double BREIT=2*Math.tan(Math.toRadians(41.5))*0.8, HOCH=2*Math.tan(Math.toRadians(41.5))*0.6;
    /** Annahme, wenn die Karte keine Gebaeudehoehe kennt. */
    static final double HAUS_ANNAHME=12, LUFT=5;
    /** Sekunden je Punkt zusaetzlich zur Strecke (ausschwingen, ausloesen, belichten): ein Foto, vier Schraegbilder mit Drehen, das senkrechte dazu. Aus der Simulation. */
    static final double JE_FOTO=2.6, JE_SCHRAEG=26.5, JE_SENKRECHT=5.5;
    /** Sekunden fuer s Meter von Halt zu Halt, mit denselben Grenzen wie im Flieger: Auf kurzen Strecken wird das Tempo nie erreicht. */
    static double strecke(double s,double v){ double r=s, u=0, t=0; while(r>0.35){ if(u>=v&&r>60){ t+=(r-60)/v; r=60; } u=Math.min(Math.min(v,Math.min(Math.sqrt(2*Flieger.BREMS*r),Flieger.K*r)),u+Flieger.ANFAHR*0.1); r-=Math.max(0.05,u)*0.1; t+=0.1; } return t; }

    int art=FLAECHE;
    final List<double[]> ecken=new ArrayList<>(), punkte=new ArrayList<>(); double[] mitte=null; double[][] haus=null; double hausHoehe=-1;
    double fHoehe=40, laengs=80, quer=70, richtung=-1, fTempo=4;             // richtung -1 = automatisch
    /** Flaeche, zwei Arten: Orthofoto = je Punkt ein Bild, immer senkrecht. Oblique (schraeg) = je Punkt vier Schraegbilder nach Nord, Ost, Sued und West, auf Wunsch dazu ein senkrechtes.
     *  sWinkel = Kameraneigung der Schraegbilder, ruhe = Neigung, solange kein Foto entsteht; Grad, negativ = nach unten. */
    boolean schraeg=false, senkrecht=false; double sWinkel=-45, sLaengs=70, sQuer=60, ruhe=-10;
    double gHoehe=20, gUnten=10, abstand=15, runden=1, gFotos=24, gTempo=3;
    double radius=30, kHoehe=30, kFotos=24, kTempo=3; boolean uhr=true;      // kFotos 0 = Kreis ohne Halt
    double pHoehe=30, pTempo=4; boolean pFoto=true; /** Punkte: statt Fotos ein Video vom ersten bis zum letzten Punkt (seit 5.3) */ boolean pVideo=false;
    // ---- seit 5.4 ----
    /** Video statt Fotos: Flaeche, Gebaeude, Kreis ohne Halt. vWinkel = Kameraneigung beim Flaechen- und Korridorvideo. */
    boolean fVideo=false, gVideo=false, kVideo=false; double vWinkel=-90;
    /** Punkte: Kurvenradius in m, 0 = eckig. Jeder Punkt darf eigene Werte tragen: {Breite, Laenge, Hoehe, Tempo, Kameraneigung}, NaN = wie die Regler. */
    double pRadius=0;
    /** Punkte: Die Kamera schaut den ganzen Flug auf diesen Ort {Breite, Laenge}, null = Blick in Flugrichtung. bHoehe = Hoehe des Blickpunkts ueber dem Startpunkt. */
    double[] blickpunkt=null; double bHoehe=0;
    /** Korridor: Bahnen laengs einer Strecke (Strasse, Weg, Leitung). */
    final List<double[]> achse=new ArrayList<>(); double koBreite=40, koHoehe=40, koLaengs=80, koQuer=70, koTempo=4; boolean koVideo=false;
    /** Fassade: senkrechtes Bildraster vor einer Wand zwischen zwei Punkten; waSeite = rechts der Richtung vom ersten zum zweiten Punkt. */
    final List<double[]> wand=new ArrayList<>(); double waAbstand=12, waUnten=5, waOben=15, waLaengs=70, waHoch=60, waTempo=2; boolean waSeite=false;
    /** Gelaendefolgen: Hoehen gelten ueber Grund statt ueber dem Startpunkt (Flaeche, Punkte, Korridor). gelaende liefert die Gelaendehoehe eines Orts in m ueber NN oder NaN, solange sie fehlt. */
    interface Gelaende { double hoehe(double la,double lo); } boolean ueberGrund=false; Gelaende gelaende=null;
    static double[] punkt(double la,double lo){ return new double[]{la,lo,Double.NaN,Double.NaN,Double.NaN}; }
    /** Eigener Wert des Punkts an Stelle k (2 Hoehe, 3 Tempo, 4 Neigung) oder sonst. */
    static double eig(double[] p,int k,double sonst){ return p.length>k&&!Double.isNaN(p[k])?p[k]:sonst; }
    int[] ende={1,0,1,1,1,0};                                                     // je Art: 0 Schweben, 1 Heimflug, 2 Landen

    static final class Ergebnis {
        final List<double[]> wp=new ArrayList<>();      // Breite, Laenge, Hoehe, Blick (NaN = Flugrichtung)
        boolean stetig=false, foto=true, video=false; /** Punkte: Blickpunkt oder null */ double[] blickpunkt; /** Feste Kameraneigung beim Foto und dazwischen (Fassade), NaN = keine */ double kamerawinkel=Double.NaN; /** Fotos je Punkt */ int je=1; double tempo, weg, dauer, winkelTempo; String fehler, warnung="", text="", kamera="";
    }

    // ---- Meter-Ebene ----
    private static final double R=6378137; private double la0, lo0;
    private void bezug(double[] p){ la0=p[0]; lo0=p[1]; }
    private double[] xy(double[] p){ return new double[]{Math.toRadians(p[1]-lo0)*R*Math.cos(Math.toRadians(la0)),Math.toRadians(p[0]-la0)*R}; }
    private double[] ll(double x,double y){ return new double[]{la0+Math.toDegrees(y/R),lo0+Math.toDegrees(x/(R*Math.cos(Math.toRadians(la0))))}; }
    static double meter(double[] a,double[] b){ double c=Math.cos(Math.toRadians((a[0]+b[0])/2)); return R*Math.hypot(Math.toRadians(a[0]-b[0]),Math.toRadians(a[1]-b[1])*c); }

    /** @param nahe Ort der Drohne bzw. des Startpunkts oder null: dort beginnt die Mission. haeuser: Umrisse, je {Breite,Laenge}; hoehen dazu, -1 = unbekannt. */
    Ergebnis rechne(double[] nahe,List<double[][]> haeuser,List<Double> hoehen){
        Ergebnis e=new Ergebnis();
        if(art==FLAECHE) flaeche(e,nahe); else if(art==GEBAEUDE) gebaeude(e,nahe); else if(art==KREIS) kreis(e,nahe); else if(art==KORRIDOR) korridor(e,nahe); else if(art==FASSADE) fassade(e,nahe); else punkte(e);
        if(e.fehler==null&&ueberGrund&&(art==FLAECHE||art==PUNKTE||art==KORRIDOR)) folgeGelaende(e,nahe);
        if(e.fehler!=null) return e;
        if(e.wp.size()>MAX_WP){ e.fehler=e.wp.size()+" Punkte, höchstens "+MAX_WP+" möglich."; return e; }
        boolean halt=e.foto&&!e.stetig; double alt=-1, bein=0; for(int i=1;i<e.wp.size();i++){ double[] a=e.wp.get(i-1), b=e.wp.get(i); double h=meter(a,b); if(Math.hypot(h,a[2]-b[2])<0.6){ e.fehler="Zwei Punkte liegen fast aufeinander."; return e; } if(h>1900){ e.fehler="Zwei Punkte sind über 1,9 km auseinander."; return e; } double s=Math.hypot(h,a[2]-b[2]); e.weg+=s; if(halt&&Math.abs(s-alt)>0.05){ alt=s; bein=strecke(s,e.tempo); } e.dauer+=halt?bein:s/e.tempo; }
        if(halt) e.dauer+=(e.je==1?JE_FOTO:JE_SCHRAEG+(e.je-4)*JE_SENKRECHT)*e.wp.size();
        if(e.dauer>18*60) warne(e,"Reicht nicht mit einem Akku, etwa "+(int)Math.ceil(e.dauer/60/18)+" Akkus. Nach dem Wechsel geht es am letzten Punkt weiter.");
        nachbarn(e,haeuser,hoehen);
        return e; }
    /** Hoehen der Punkte ans Gelaende haengen: Hoehe = Reglerwert + Gelaende am Punkt - Gelaende am Startpunkt. Ohne Fotos werden lange Strecken alle 25 m geteilt, damit eine Kuppe dazwischen nicht hochragt. */
    private void folgeGelaende(Ergebnis e,double[] start){
        if(gelaende==null||start==null){ e.fehler="Für die Höhe über Grund muss die Drohne oder der Startpunkt bekannt sein."; return; }
        double h0=gelaende.hoehe(start[0],start[1]); if(Double.isNaN(h0)){ e.fehler="Geländedaten werden geladen …"; return; } List<double[]> l=new ArrayList<>();
        for(int i=0;i<e.wp.size();i++){ double[] b=e.wp.get(i); if(i>0&&!e.foto){ double[] a=e.wp.get(i-1); double d=meter(a,b); int n=(int)Math.floor(d/25); for(int k=1;k<=n&&d/(n+1)>=3;k++){ double t=k/(double)(n+1); double[] z=b.clone(); z[0]=a[0]+(b[0]-a[0])*t; z[1]=a[1]+(b[1]-a[1])*t; z[2]=a[2]+(b[2]-a[2])*t; l.add(z); } } l.add(b.clone()); }
        double tief=1e9, hoch=-1e9; for(double[] w:l){ double g=gelaende.hoehe(w[0],w[1]); if(Double.isNaN(g)){ e.fehler="Geländedaten werden geladen …"; return; } w[2]=Math.rint((w[2]+g-h0)*10)/10; tief=Math.min(tief,w[2]); hoch=Math.max(hoch,w[2]); }
        if(tief<5){ e.fehler="Das Gelände fällt zu weit ab: Ein Punkt läge "+m(tief)+" über dem Startpunkt, mindestens 5 m müssen es sein."; return; }
        if(hoch>115){ e.fehler="Das Gelände steigt zu weit an: Ein Punkt läge "+m(hoch)+" über dem Startpunkt, höchstens 115 m gehen."; return; }
        e.wp.clear(); e.wp.addAll(l); e.text+=(e.text.isEmpty()?"":", ")+"folgt dem Gelände, "+Math.round(tief)+" bis "+Math.round(hoch)+" m über dem Startpunkt";
        warne(e,"Geländedaten sind grob (Raster etwa 15 bis 30 m, einige Meter Fehler) und kennen weder Bäume noch Häuser. Genug Höhe über Grund lassen."); }
    private static void warne(Ergebnis e,String t){ e.warnung+=(e.warnung.isEmpty()?"":"\n")+t; }
    private static String m(double v){ return String.format(Locale.GERMANY,v<10?"%.1f m":"%.0f m",v); }

    // ---- Flaeche: Bahnen hin und her, Fotos senkrecht nach unten ----
    private void flaeche(Ergebnis e,double[] nahe){
        if(ecken.size()<3){ e.fehler=ecken.isEmpty()?"Tippe die Ecken der Fläche auf die Karte.":"Noch "+(3-ecken.size())+(ecken.size()==2?" Ecke":" Ecken")+" antippen."; return; }
        e.tempo=fTempo; bahnen(e,fHoehe,nahe,fVideo);
        if(e.wp.size()<2){ e.fehler="Die Fläche ist zu klein für diese Höhe."; return; }
        if(e.wp.size()>MAX_WP){ int n=e.wp.size(); e.wp.clear(); String rat="Fläche verkleinern oder Überlappung senken."; for(double h=Math.ceil(fHoehe);h<=115;h++){ Ergebnis p=new Ergebnis(); bahnen(p,h,nahe,fVideo); if(p.wp.size()<=MAX_WP){ rat="Ab "+Math.round(h)+" m Höhe passt es."; break; } }
            e.fehler=n+(schraeg?" Punkte":" Fotos")+", höchstens "+MAX_WP+" möglich. "+rat; return; }
        double cm=fHoehe*BREIT/40;                                              // je Bildpunkt, wenn die Kamera senkrecht schaut
        if(fVideo){ e.foto=false; e.video=true; e.kamera="Kamera "+neigung(vWinkel); e.text="Video über die ganze Fläche, Bahn für Bahn"; return; }
        if(!schraeg){ e.kamera="Kamera senkrecht nach unten (90°)"; e.text=String.format(Locale.GERMANY,"%.1f cm je Bildpunkt",cm); return; }
        boolean dazu=senkrecht&&sWinkel>-90; e.je=dazu?5:4; e.kamera="Je Punkt 4 Fotos nach Nord, Ost, Süd, West, "+neigung(sWinkel)+(dazu?", dazu 1 senkrecht":"");
        e.text=sWinkel>-15?"Vor allem Horizont und Himmel im Bild":String.format(Locale.GERMANY,"%.1f cm je Bildpunkt in der Bildmitte",cm/Math.sin(Math.toRadians(-sWinkel)))+(sWinkel>-28?", oben Himmel im Bild":""); }
    /** Kameraneigung in Worten; das Bild reicht je 28 Grad darueber und darunter. */
    static String neigung(double w){ long g=Math.round(w); return g==0?"waagerecht":Math.abs(g)+"° nach "+(g<0?"unten":"oben"); }
    private void bahnen(Ergebnis e,double h,double[] nahe,boolean nurEnden){
        bezug(ecken.get(0)); int n=ecken.size(); double[][] p=new double[n][]; for(int i=0;i<n;i++) p[i]=xy(ecken.get(i));
        double w=richtung; if(w<0){ double best=1e18; w=0; for(int i=0;i<n;i++){ double[] a=p[i], b=p[(i+1)%n]; if(Math.hypot(b[0]-a[0],b[1]-a[1])<0.5) continue; double r=(Math.toDegrees(Math.atan2(b[0]-a[0],b[1]-a[1]))+360)%180, br=breite(p,r); if(br<best-0.01){ best=br; w=r; } } }
        double s=Math.sin(Math.toRadians(w)), c=Math.cos(Math.toRadians(w)), min=1e18, max=-1e18; double[] u=new double[n], v=new double[n];
        for(int i=0;i<n;i++){ u[i]=p[i][0]*s+p[i][1]*c; v[i]=p[i][0]*c-p[i][1]*s; min=Math.min(min,v[i]); max=Math.max(max,v[i]); }       // u laengs, v quer zur Bahn
        double sp=Math.max(1,h*BREIT*(1-(schraeg?sQuer:quer)/100)), st=Math.max(1,h*HOCH*(1-(schraeg?sLaengs:laengs)/100)); int bahnen=(int)Math.max(1,Math.ceil((max-min)/sp-1e-6)); if(bahnen>400){ for(int i=0;i<401;i++) e.wp.add(new double[4]); return; }
        boolean auf=true;
        for(int k=0;k<bahnen;k++){ double x=min+(max-min)*(k+0.5)/bahnen, a=1e18, b=-1e18;
            for(int i=0;i<n;i++){ int j=(i+1)%n; if((v[i]<=x)==(v[j]<=x)) continue; double y=u[i]+(u[j]-u[i])*(x-v[i])/(v[j]-v[i]); a=Math.min(a,y); b=Math.max(b,y); }
            if(b<a) continue; int m=nurEnden?(b-a<1?0:1):b-a<st/2?0:(int)Math.ceil((b-a)/st-1e-6);
            if(e.wp.size()+m>5000) return;
            for(int i=0;i<=m;i++){ double y=m==0?(a+b)/2:auf?a+(b-a)*i/m:b-(b-a)*i/m; double[] q=ll(x*c+y*s,-x*s+y*c); e.wp.add(new double[]{q[0],q[1],h,Double.NaN}); } auf=!auf; }
        if(nahe!=null&&e.wp.size()>1&&meter(nahe,e.wp.get(e.wp.size()-1))<meter(nahe,e.wp.get(0))) java.util.Collections.reverse(e.wp); }
    private static double breite(double[][] p,double grad){ double s=Math.sin(Math.toRadians(grad)), c=Math.cos(Math.toRadians(grad)), a=1e18, b=-1e18; for(double[] q:p){ double v=q[0]*c-q[1]*s; a=Math.min(a,v); b=Math.max(b,v); } return b-a; }
    /** Neue Ecke dort einfuegen, wo der Umriss am wenigsten laenger wird: so ueberkreuzt er sich nicht. */
    void ecke(double[] n){ int k=ecken.size(), wo=k; if(k>=3){ double best=1e18; for(int i=0;i<k;i++){ double[] a=ecken.get(i), b=ecken.get((i+1)%k); double z=meter(a,n)+meter(n,b)-meter(a,b); if(z<best){ best=z; wo=i+1; } } } ecken.add(wo,n); }

    // ---- Gebaeude: Runden im festen Abstand um den Umriss, Blick zur Fassade ----
    private void gebaeude(Ergebnis e,double[] nahe){
        if(haus==null){ e.fehler="Tippe ein Gebäude an."; return; }
        e.tempo=gTempo; bezug(haus[0]); double[][] h=huelle(haus); if(h.length<3){ e.fehler="Der Umriss ist unbrauchbar."; return; }
        int r=(int)runden; double unten=r>1?Math.min(gUnten,gHoehe):gHoehe; int k=(int)gFotos; double[][] ring;
        while(true){ ring=ring(h,abstand,k,nahe==null?null:xy(nahe)); if(kleinsterAbstand(ring,h)>=0.75*abstand) break; if(++k*r>MAX_WP) break; }    // zu wenige Punkte wuerden Hausecken abschneiden
        if(k*r>MAX_WP){ e.fehler=k*r+" Punkte, höchstens "+MAX_WP+" möglich. Weniger Runden oder weniger Fotos wählen."; return; }
        for(int q=0;q<r;q++){ double z=r==1?gHoehe:gHoehe-(gHoehe-unten)*q/(r-1); for(double[] p:ring){ double[] o=ll(p[0],p[1]); e.wp.add(new double[]{o[0],o[1],z,p[2]}); } }      // von oben nach unten
        double dach=hausHoehe>0?hausHoehe:8; int w1=winkel(gHoehe-dach/2,abstand), w2=winkel(unten-dach/2,abstand); e.kamera="Kamera etwa "+w1+"° nach unten"+(r>1&&w1-w2>12?" (unterste Runde "+w2+"°)":"");
        e.text=(hausHoehe>0?"Gebäude laut Karte etwa "+m(hausHoehe)+" hoch":"Gebäudehöhe unbekannt")+(gVideo?", Video ohne Halt":", "+k+" Fotos je Runde"); if(gVideo){ e.foto=false; e.video=true; }
        if(gHoehe<(hausHoehe>0?hausHoehe:HAUS_ANNAHME)+LUFT) warne(e,"Die Anfangshöhe ist nicht sicher über dem Dach: der Weg zum ersten Punkt muss frei sein.");
        if(ende[GEBAEUDE]==1) warne(e,"Der Rückweg am Ende führt geradeaus, eventuell über das Gebäude."); }
    private static int winkel(double hoch,double weit){ return (int)Math.max(0,Math.min(90,Math.round(Math.toDegrees(Math.atan2(hoch,weit))/5)*5)); }
    /** Konvexe Huelle in Metern, im Uhrzeigersinn. */
    private double[][] huelle(double[][] u){
        List<double[]> p=new ArrayList<>(); for(double[] q:u) p.add(xy(q)); p.sort((a,b)->a[0]!=b[0]?Double.compare(a[0],b[0]):Double.compare(a[1],b[1]));
        List<double[]> h=new ArrayList<>(); for(int t=0;t<2;t++){ int ab=h.size(); for(double[] q:p){ while(h.size()>=ab+2){ double[] a=h.get(h.size()-2), b=h.get(h.size()-1); if((b[0]-a[0])*(q[1]-a[1])-(b[1]-a[1])*(q[0]-a[0])<-1e-9) break; h.remove(h.size()-1); } h.add(q); } h.remove(h.size()-1); java.util.Collections.reverse(p); }
        return h.toArray(new double[0][]); }
    /** k Punkte {x, y, Blick} gleichmaessig auf der Linie im Abstand d um die Huelle. */
    private static double[][] ring(double[][] h,double d,int k,double[] nahe){
        int n=h.length; double[] len=new double[n], bog=new double[n], ri=new double[n]; double ges=0;
        for(int i=0;i<n;i++){ double[] a=h[i], b=h[(i+1)%n]; len[i]=Math.hypot(b[0]-a[0],b[1]-a[1]); ri[i]=Math.atan2(b[0]-a[0],b[1]-a[1]); }
        for(int i=0;i<n;i++){ double w=ri[(i+1)%n]-ri[i]; while(w<0) w+=2*Math.PI; while(w>=2*Math.PI) w-=2*Math.PI; bog[i]=w*d; ges+=len[i]+bog[i]; }
        double s0=0; if(nahe!=null){ double best=1e18; for(int i=0;i<360;i++){ double[] p=auf(h,len,bog,ri,d,ges*i/360); double z=Math.hypot(p[0]-nahe[0],p[1]-nahe[1]); if(z<best){ best=z; s0=ges*i/360; } } }
        double[][] r=new double[k][]; for(int i=0;i<k;i++) r[i]=auf(h,len,bog,ri,d,(s0+ges*i/k)%ges); return r; }
    private static double[] auf(double[][] h,double[] len,double[] bog,double[] ri,double d,double s){
        int n=h.length; for(int i=0;i<n;i++){ double[] a=h[i], b=h[(i+1)%n];
            if(s<=len[i]){ double t=ri[i], q=t-Math.PI/2; return new double[]{a[0]+Math.sin(t)*s+Math.sin(q)*d,a[1]+Math.cos(t)*s+Math.cos(q)*d,grad(q+Math.PI)}; } s-=len[i];
            if(s<=bog[i]){ double q=ri[i]-Math.PI/2+s/d; return new double[]{b[0]+Math.sin(q)*d,b[1]+Math.cos(q)*d,grad(q+Math.PI)}; } s-=bog[i]; }
        return auf(h,len,bog,ri,d,0); }
    static double grad(double bogen){ double g=Math.toDegrees(bogen)%360; if(g>180) g-=360; if(g<=-180) g+=360; return Math.rint(g); }
    private static double kleinsterAbstand(double[][] ring,double[][] h){ double m=1e18; for(int i=0;i<ring.length;i++) m=Math.min(m,abstand(ring[i],ring[(i+1)%ring.length],h)); return m; }

    // ---- Kreis ----
    private void kreis(Ergebnis e,double[] nahe){
        if(mitte==null){ e.fehler="Tippe die Mitte des Kreises an."; return; }
        e.tempo=kTempo; bezug(mitte); double a0=0; if(nahe!=null){ double[] n=xy(nahe); a0=Math.atan2(n[0],n[1]); }
        e.stetig=kFotos<1; int k=e.stetig?72:(int)kFotos; for(int i=0;i<(e.stetig?k+1:k);i++){ double w=a0+(uhr?1:-1)*2*Math.PI*i/k; double[] o=ll(Math.sin(w)*radius,Math.cos(w)*radius); e.wp.add(new double[]{o[0],o[1],kHoehe,grad(w+Math.PI)}); }
        e.kamera="Kamera etwa "+winkel(kHoehe,radius)+"° nach unten"; e.foto=!e.stetig; e.winkelTempo=Math.toDegrees(kTempo/radius);
        if(e.stetig&&(e.winkelTempo<1||e.winkelTempo>30)) e.fehler=e.winkelTempo<1?"Für diesen Radius zu langsam: mindestens "+m(Math.ceil(Math.toRadians(1)*radius*10)/10).replace(" m"," m/s"):"Für diesen Radius zu schnell.";
        else e.text=e.stetig?(kVideo?"Fliegt im Kreis und filmt, bis du STOPP drückst.":"Fliegt im Kreis, bis du STOPP drückst. Filmen oder Fotos selbst auslösen."):"Hält an jedem Punkt für ein Foto zur Mitte"; e.video=e.stetig&&kVideo; }

    // ---- Freie Punkte ----
    private void punkte(Ergebnis e){
        if(punkte.size()<2){ e.fehler=punkte.isEmpty()?"Tippe die Wegpunkte der Reihe nach an.":"Noch ein Punkt fehlt."; return; }
        e.tempo=pTempo; e.foto=pFoto; e.video=!pFoto&&pVideo; List<double[]> l=new ArrayList<>();
        for(double[] p:punkte) l.add(new double[]{p[0],p[1],eig(p,2,pHoehe),Double.NaN,eig(p,3,0),eig(p,4,Double.NaN)});          // Breite, Laenge, Hoehe, Blick, eigenes Tempo (0 = wie die Mission), Kameraneigung (NaN = keine Vorgabe)
        if(!pFoto&&pRadius>0) l=runde(l,pRadius); e.wp.addAll(l); e.blickpunkt=blickpunkt;
        e.text=(pFoto?"Ein Foto an jedem Punkt":e.video?"Video vom ersten bis zum letzten Punkt":"Ohne Fotos")+(blickpunkt!=null?", Kamera bleibt auf dem Blickpunkt":", Blick in Flugrichtung"); }
    /** Engere Boegen fliegt eine traege Drohne nicht sauber: darunter bleibt die Ecke. */ static final double RADIUS_MIN=8;
    /** Ecken durch Kreisboegen ersetzen. Der Radius ist hoechstens R und so klein, dass der Bogen hoechstens 45 % der kuerzeren Nachbarstrecke braucht. Ein Bogenpunkt alle 15 Grad; Hoehe, Tempo und Neigung vom Eckpunkt. */
    private List<double[]> runde(List<double[]> l,double R){
        if(l.size()<3) return l; bezug(l.get(0)); List<double[]> r=new ArrayList<>(); r.add(l.get(0));
        for(int i=1;i<l.size()-1;i++){ double[] A=xy(l.get(i-1)), B=xy(l.get(i)), C=xy(l.get(i+1)); double ax=A[0]-B[0], ay=A[1]-B[1], cx=C[0]-B[0], cy=C[1]-B[1], la=Math.hypot(ax,ay), lc=Math.hypot(cx,cy);
            if(la<1||lc<1){ r.add(l.get(i)); continue; } ax/=la; ay/=la; cx/=lc; cy/=lc; double w=Math.acos(Math.max(-1,Math.min(1,ax*cx+ay*cy)));          // Innenwinkel der Ecke
            if(Math.PI-w<Math.toRadians(8)||w<Math.toRadians(10)){ r.add(l.get(i)); continue; }                                 // fast gerade oder Spitzkehre: Ecke lassen
            double t=Math.min(R/Math.tan(w/2),0.45*Math.min(la,lc)), rad=t*Math.tan(w/2); if(rad<RADIUS_MIN){ r.add(l.get(i)); continue; }   // t = Abstand der Beruehrpunkte von der Ecke
            double hx=ax+cx, hy=ay+cy, hl=Math.hypot(hx,hy), mx=B[0]+hx/hl*rad/Math.sin(w/2), my=B[1]+hy/hl*rad/Math.sin(w/2);
            double a1=Math.atan2(B[0]+ax*t-mx,B[1]+ay*t-my), a2=Math.atan2(B[0]+cx*t-mx,B[1]+cy*t-my), da=a2-a1; while(da>Math.PI) da-=2*Math.PI; while(da<-Math.PI) da+=2*Math.PI;
            int n=Math.min((int)Math.ceil(Math.abs(da)/Math.toRadians(15)),(int)(rad*Math.abs(da)/1.5)); if(n<1){ r.add(l.get(i)); continue; }      // Bogenpunkte mindestens 1,5 m auseinander
            double vb=0.25*rad;                                                                                          // im Bogen nur so schnell, dass auch eine traege Drohne der Richtung folgt: 8 m Radius 2 m/s, 24 m Radius 6 m/s
            for(int k=0;k<=n;k++){ double a=a1+da*k/n; double[] o=ll(mx+Math.sin(a)*rad,my+Math.cos(a)*rad), z=l.get(i).clone(); z[0]=o[0]; z[1]=o[1]; if(k>0&&vb<(z[4]>0?z[4]:pTempo)) z[4]=vb; r.add(z); } }
        r.add(l.get(l.size()-1)); return r; }

    // ---- Korridor: Bahnen laengs einer Strecke ----
    private void korridor(Ergebnis e,double[] nahe){
        if(achse.size()<2){ e.fehler=achse.isEmpty()?"Tippe den Verlauf der Strecke der Reihe nach an.":"Noch ein Punkt fehlt."; return; }
        e.tempo=koTempo; bezug(achse.get(0)); int n=achse.size(); double[][] p=new double[n][]; for(int i=0;i<n;i++) p[i]=xy(achse.get(i));
        for(int i=1;i<n;i++) if(Math.hypot(p[i][0]-p[i-1][0],p[i][1]-p[i-1][1])<2){ e.fehler="Zwei Punkte liegen fast aufeinander."; return; }
        double sp=Math.max(1,koHoehe*BREIT*(1-koQuer/100)), st=Math.max(1,koHoehe*HOCH*(1-koLaengs/100)); int bahnen=(int)Math.max(1,Math.ceil(koBreite/sp-1e-6)); boolean hin=true;
        for(int k=0;k<bahnen;k++){ List<double[]> li=versetzt(p,bahnen==1?0:-koBreite/2+koBreite*(k+0.5)/bahnen), pk=new ArrayList<>();
            if(koVideo) pk.addAll(li); else { double len=0; for(int i=1;i<li.size();i++) len+=Math.hypot(li.get(i)[0]-li.get(i-1)[0],li.get(i)[1]-li.get(i-1)[1]); int m=(int)Math.max(1,Math.ceil(len/st-1e-6)); if(e.wp.size()+m>5000) break; for(int j=0;j<=m;j++) pk.add(entlang(li,len*j/m)); }
            if(!hin) java.util.Collections.reverse(pk); for(double[] q:pk){ double[] o=ll(q[0],q[1]); e.wp.add(new double[]{o[0],o[1],koHoehe,Double.NaN}); } hin=!hin; }
        if(nahe!=null&&e.wp.size()>1&&meter(nahe,e.wp.get(e.wp.size()-1))<meter(nahe,e.wp.get(0))) java.util.Collections.reverse(e.wp);
        e.foto=!koVideo; e.video=koVideo; e.kamera=koVideo?"Kamera "+neigung(vWinkel):"Kamera senkrecht nach unten (90°)";
        e.text=(bahnen==1?"1 Bahn":bahnen+" Bahnen")+(koVideo?", Video ohne Halt":String.format(Locale.GERMANY,", %.1f cm je Bildpunkt",koHoehe*BREIT/40)); }
    /** Linie p um off Meter nach rechts versetzt; an Knicken auf Gehrung, hoechstens das Dreifache. */
    private static List<double[]> versetzt(double[][] p,double off){ int n=p.length; List<double[]> r=new ArrayList<>();
        for(int i=0;i<n;i++){ double nx=0, ny=0; for(int j=i-1;j<=i;j++){ if(j<0||j+1>=n) continue; double dx=p[j+1][0]-p[j][0], dy=p[j+1][1]-p[j][1], l=Math.hypot(dx,dy); nx+=dy/l; ny-=dx/l; }
            double l=Math.hypot(nx,ny), k=i>0&&i<n-1?Math.min(3,2/Math.max(l,1e-6)):1; r.add(l<1e-6?new double[]{p[i][0],p[i][1]}:new double[]{p[i][0]+nx/l*off*k,p[i][1]+ny/l*off*k}); } return r; }
    /** Punkt nach s Metern auf der Linie. */
    private static double[] entlang(List<double[]> l,double s){ for(int i=1;i<l.size();i++){ double[] a=l.get(i-1), b=l.get(i); double d=Math.hypot(b[0]-a[0],b[1]-a[1]); if(s<=d||i==l.size()-1){ double t=d<1e-9?0:Math.min(1,s/d); return new double[]{a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t}; } s-=d; } return l.get(0); }

    // ---- Fassade: Reihen uebereinander vor einer Wand, Blick waagerecht zur Wand ----
    private void fassade(Ergebnis e,double[] nahe){
        if(wand.size()<2){ e.fehler=wand.isEmpty()?"Tippe die beiden Enden der Wand an.":"Noch das zweite Ende der Wand antippen."; return; }
        bezug(wand.get(0)); double[] b=xy(wand.get(1)); double L=Math.hypot(b[0],b[1]); if(L<3){ e.fehler="Die Wand ist zu kurz."; return; }
        double oben=Math.max(waOben,waUnten), ux=b[0]/L, uy=b[1]/L, s=waSeite?1:-1, nx=uy*s, ny=-ux*s, blick=grad(Math.atan2(-nx,-ny));       // nx, ny zeigt von der Wand zur Drohne
        double st=Math.max(0.8,waAbstand*BREIT*(1-waLaengs/100)), sh=Math.max(0.8,waAbstand*HOCH*(1-waHoch/100)); int spalten=(int)Math.max(1,Math.ceil(L/st-1e-6)), reihen=oben-waUnten<0.5?1:(int)Math.ceil((oben-waUnten)/sh-1e-6)+1; boolean hin=true;
        if((spalten+1)*reihen>MAX_WP){ e.fehler=(spalten+1)*reihen+" Fotos, höchstens "+MAX_WP+" möglich. Größerer Abstand oder weniger Überlappung."; return; }
        for(int j=0;j<reihen;j++){ double h=reihen==1?oben:oben-(oben-waUnten)*j/(reihen-1); for(int i=0;i<=spalten;i++){ double t=L*(hin?i:spalten-i)/spalten; double[] o=ll(ux*t+nx*waAbstand,uy*t+ny*waAbstand); e.wp.add(new double[]{o[0],o[1],h,blick}); } hin=!hin; }
        e.tempo=waTempo; e.foto=true; e.kamera="Kamera waagerecht"; e.kamerawinkel=0; e.text=(reihen==1?"1 Reihe":reihen+" Reihen")+String.format(Locale.GERMANY,", %.1f cm je Bildpunkt",waAbstand*BREIT/40);
        warne(e,"Keine Hinderniserkennung: Der Abstand zur Wand stimmt nur so genau wie Karte und GPS (einige Meter). Vordächer, Bäume und Leitungen beachten."); }

    // ---- Abstand zu anderen Gebaeuden ----
    private void nachbarn(Ergebnis e,List<double[][]> haeuser,List<Double> hoehen){
        if(haeuser==null) return; int n=e.wp.size(), nah=0; double tief=1e9; double[][] w=new double[n][]; double x1=1e18,x2=-1e18,y1=1e18,y2=-1e18;
        for(int i=0;i<n;i++){ w[i]=xy(e.wp.get(i)); tief=Math.min(tief,e.wp.get(i)[2]); x1=Math.min(x1,w[i][0]); x2=Math.max(x2,w[i][0]); y1=Math.min(y1,w[i][1]); y2=Math.max(y2,w[i][1]); }
        for(int k=0;k<haeuser.size();k++){ double[][] h=haeuser.get(k); double hh=hoehen.get(k)>0?hoehen.get(k):HAUS_ANNAHME; if(h==haus||tief>=hh+LUFT) continue;
            double[] q=xy(h[0]); if(q[0]<x1-300||q[0]>x2+300||q[1]<y1-300||q[1]>y2+300) continue; double[][] u=new double[h.length][]; double a1=1e18,a2=-1e18,b1=1e18,b2=-1e18; for(int i=0;i<h.length;i++){ u[i]=xy(h[i]); a1=Math.min(a1,u[i][0]-LUFT); a2=Math.max(a2,u[i][0]+LUFT); b1=Math.min(b1,u[i][1]-LUFT); b2=Math.max(b2,u[i][1]+LUFT); }
            for(int i=0;i<n;i++){ if(Math.min(e.wp.get(i)[2],e.wp.get(Math.max(0,i-1))[2])>=hh+LUFT) continue; double[] c=w[Math.max(0,i-1)], g=w[i]; if(Math.max(c[0],g[0])<a1||Math.min(c[0],g[0])>a2||Math.max(c[1],g[1])<b1||Math.min(c[1],g[1])>b2) continue; if(abstand(w[Math.max(0,i-1)],w[i],u)<LUFT){ nah++; break; } } }
        if(nah>0) warne(e,nah==1?"Der Weg kommt einem anderen Gebäude zu nahe.":"Der Weg kommt "+nah+" anderen Gebäuden zu nahe."); }
    /** Kleinster Abstand der Strecke a-b zum Vieleck u, 0 bei Schnitt oder wenn sie darin liegt. */
    static double abstand(double[] a,double[] b,double[][] u){ if(drin(a[0],a[1],u)) return 0; double m=1e18; for(int i=0;i<u.length;i++){ double[] c=u[i], d=u[(i+1)%u.length]; if(schnitt(a,b,c,d)) return 0; m=Math.min(m,Math.min(Math.min(zu(a,c,d),zu(b,c,d)),Math.min(zu(c,a,b),zu(d,a,b)))); } return m; }
    private static double zu(double[] p,double[] a,double[] b){ double x=b[0]-a[0], y=b[1]-a[1], l=x*x+y*y, t=l==0?0:Math.max(0,Math.min(1,((p[0]-a[0])*x+(p[1]-a[1])*y)/l)); return Math.hypot(p[0]-a[0]-t*x,p[1]-a[1]-t*y); }
    private static double sei(double[] a,double[] b,double[] c){ return (b[0]-a[0])*(c[1]-a[1])-(b[1]-a[1])*(c[0]-a[0]); }
    private static boolean schnitt(double[] a,double[] b,double[] c,double[] d){ return sei(a,b,c)*sei(a,b,d)<0&&sei(c,d,a)*sei(c,d,b)<0; }
    static boolean drin(double x,double y,double[][] u){ boolean in=false; for(int i=0,j=u.length-1;i<u.length;j=i++) if((u[i][1]>y)!=(u[j][1]>y)&&x<(u[j][0]-u[i][0])*(y-u[i][1])/(u[j][1]-u[i][1])+u[i][0]) in=!in; return in; }
}
