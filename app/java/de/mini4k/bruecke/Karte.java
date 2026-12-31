package de.mini4k.bruecke;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;

/** Karte (basemap.de) und Luftbild (LGLN, Niedersachsen, 20 cm) mit Plattenspeicher, dazu Gebaeudeumrisse aus OpenStreetMap.
 *  Alles einmal Geladene bleibt auf dem Tablet und ist draussen ohne Internet da. */
final class Kartendaten {
    static final int KARTE=0, LUFT=1; static final String KENNUNG="Mini4K-Planer/2.2";
    static final int[] MAXZ={19,18};
    static final class Haus { double[][] u; double hoehe=-1, s=90, n=-90, w=180, o=-180; }

    final File ordner; final Runnable neu; volatile String fehler=null; volatile long fehlerMs=0;
    private final android.util.LruCache<String,Bitmap> mem=new android.util.LruCache<String,Bitmap>(64<<20){ protected int sizeOf(String k,Bitmap b){ return b.getByteCount(); } };
    private final Map<String,Long> gesperrt=new ConcurrentHashMap<>(); private final Set<String> laeuft=ConcurrentHashMap.newKeySet(), leer=ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor netz=new ThreadPoolExecutor(4,4,1,TimeUnit.SECONDS,new LinkedBlockingDeque<Runnable>(){ public boolean offer(Runnable r){ return offerFirst(r); } });   // zuletzt Gebrauchtes zuerst
    private final ExecutorService osm=Executors.newSingleThreadExecutor();
    final Map<String,List<Haus>> haeuser=new ConcurrentHashMap<>();
    Kartendaten(File o,Runnable neu){ ordner=o; this.neu=neu; netz.allowCoreThreadTimeOut(true); }
    void ende(){ netz.shutdownNow(); osm.shutdownNow(); }

    static String url(int l,int z,int x,int y){
        if(l==KARTE) return "https://sgx.geodatenzentrum.de/wmts_basemapde/tile/1.0.0/de_basemapde_web_raster_farbe/default/GLOBAL_WEBMERCATOR/"+z+"/"+y+"/"+x+".png";
        double o=Math.PI*6378137, s=2*o/(1<<z); return "https://opendata.lgln.niedersachsen.de/doorman/noauth/dop_wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=ni_dop20&STYLES=&CRS=EPSG:3857&WIDTH=512&HEIGHT=512&FORMAT=image/jpeg&BBOX="
            +String.format(Locale.ROOT,"%.3f,%.3f,%.3f,%.3f",-o+x*s,o-(y+1)*s,-o+(x+1)*s,o-y*s); }
    private File datei(int l,int z,int x,int y){ return new File(ordner,(l==KARTE?"karte/":"luft/")+z+"/"+x+"/"+y); }
    static byte[] lade(String url,String form) throws IOException {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(); c.setConnectTimeout(8000); c.setReadTimeout(25000); c.setRequestProperty("User-Agent",KENNUNG);
        try { if(form!=null){ c.setDoOutput(true); try(OutputStream o=c.getOutputStream()){ o.write(form.getBytes("UTF-8")); } }
            if(c.getResponseCode()!=200) throw new IOException("Dienst meldet "+c.getResponseCode());
            try(InputStream i=c.getInputStream()){ return alles(i); } } finally { c.disconnect(); } }
    private static byte[] alles(InputStream i) throws IOException { ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] b=new byte[16384]; int n; while((n=i.read(b))>0){ o.write(b,0,n); if(o.size()>30000000) throw new IOException("zu groß"); } return o.toByteArray(); }
    private static void sichere(File f,byte[] d) throws IOException { f.getParentFile().mkdirs(); File t=new File(f.getPath()+"."+Thread.currentThread().getId()); try(FileOutputStream o=new FileOutputStream(t)){ o.write(d); } if(!t.renameTo(f)) t.delete(); }
    private static byte[] lies(File f) throws IOException { try(InputStream i=new FileInputStream(f)){ return alles(i); } }
    private void panne(Exception e){ fehler=e instanceof java.net.UnknownHostException||e instanceof java.net.ConnectException||e instanceof java.net.SocketException||String.valueOf(e.getMessage()).contains("EPERM")?"Kein Internet":"Kartendienst antwortet nicht"; fehlerMs=MainActivity.uhr(); Protokoll.i(MainActivity.TAG,"KARTE "+e); }

    // ---- Gelaendehoehen (seit 5.4): Terrarium-Kacheln (Mapzen, AWS Open Data), Raster rund 15 m bei 52 Grad Nord, Hoehen in dm ----
    static final int GZ=13; private final android.util.LruCache<String,int[]> hoehen=new android.util.LruCache<>(12);
    /** Gelaendehoehe in m ueber NN, zwischen den Rasterpunkten gemittelt. NaN, solange die Kachel fehlt: Dann wird sie geholt, danach ruft neu. */
    double gelaende(double la,double lo){ double n=1<<GZ, fx=(lo+180)/360*n, fy=(1-Math.log(Math.tan(Math.toRadians(la))+1/Math.cos(Math.toRadians(la)))/Math.PI)/2*n; final int x=(int)Math.floor(fx), y=(int)Math.floor(fy); final String k="h/"+x+"/"+y; int[] h=hoehen.get(k);
        if(h==null){ Long s=gesperrt.get(k); if(s!=null&&MainActivity.uhr()<s||!laeuft.add(k)) return Double.NaN;
            try { netz.execute(()->{ File f=new File(ordner,"hoehe/"+GZ+"/"+x+"/"+y); try { boolean da=f.exists(); byte[] d=da?lies(f):lade("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/"+GZ+"/"+x+"/"+y+".png",null); Bitmap b=BitmapFactory.decodeByteArray(d,0,d.length); if(b==null||b.getWidth()!=256||b.getHeight()!=256){ if(da) f.delete(); throw new IOException("keine Höhendaten"); } if(!da) sichere(f,d);
                    int[] p=new int[65536]; b.getPixels(p,0,256,0,0,256,256); for(int i=0;i<65536;i++){ int c=p[i]; p[i]=(int)Math.round((((c>>16&255)*256+(c>>8&255)+(c&255)/256.0)-32768)*10); } hoehen.put(k,p); if(!da) fehler=null; neu.run(); }
                catch(Exception e){ gesperrt.put(k,MainActivity.uhr()+15000); panne(e); neu.run(); } finally { laeuft.remove(k); } }); } catch(RejectedExecutionException e){ laeuft.remove(k); }
            return Double.NaN; }
        double px=Math.max(0,Math.min(255,(fx-x)*256-0.5)), py=Math.max(0,Math.min(255,(fy-y)*256-0.5)); int ix=(int)Math.min(254,Math.floor(px)), iy=(int)Math.min(254,Math.floor(py)); double ax=px-ix, ay=py-iy;
        return ((h[iy*256+ix]*(1-ax)+h[iy*256+ix+1]*ax)*(1-ay)+(h[iy*256+256+ix]*(1-ax)+h[iy*256+256+ix+1]*ax)*ay)/10; }

    /** Kachel aus dem Speicher; fehlt sie, wird sie im Hintergrund geholt und null geliefert. */
    Bitmap hol(int l,int z,int x,int y,boolean holen){ String k=l+"/"+z+"/"+x+"/"+y; Bitmap b=mem.get(k); if(b!=null||!holen||leer.contains(k)) return b;
        Long s=gesperrt.get(k); if(s!=null&&MainActivity.uhr()<s) return null; if(!laeuft.add(k)) return null;
        while(netz.getQueue().size()>80){ Runnable alt=((LinkedBlockingDeque<Runnable>)netz.getQueue()).pollLast(); if(alt instanceof Auftrag) laeuft.remove(((Auftrag)alt).k); }
        try { netz.execute(new Auftrag(k,()->{ File f=datei(l,z,x,y); try { boolean da=f.exists(); byte[] d=da?lies(f):lade(url(l,z,x,y),null); Bitmap n=BitmapFactory.decodeByteArray(d,0,d.length); if(n==null){ if(da) f.delete(); throw new IOException("keine Bilddaten"); } if(!da) sichere(f,d);
                if(l==LUFT&&weiss(n)) leer.add(k); else mem.put(k,n); if(!da) fehler=null; neu.run(); }
            catch(Exception e){ gesperrt.put(k,MainActivity.uhr()+15000); if(!(e instanceof InterruptedIOException)||e instanceof java.net.SocketTimeoutException) panne(e); neu.run(); } finally { laeuft.remove(k); } })); }
        catch(RejectedExecutionException e){ laeuft.remove(k); }
        return null; }
    boolean ohneBild(int z,int x,int y){ return leer.contains(LUFT+"/"+z+"/"+x+"/"+y); }
    private static final class Auftrag implements Runnable { final String k; final Runnable r; Auftrag(String k,Runnable r){ this.k=k; this.r=r; } public void run(){ r.run(); } }
    /** Ausserhalb Niedersachsens liefert der Dienst weisse Bilder. */
    private static boolean weiss(Bitmap b){ for(int i=0;i<64;i++) if((b.getPixel((i%8*2+1)*b.getWidth()/16,(i/8*2+1)*b.getHeight()/16)&0xffffff)<0xfafafa) return false; return true; }

    // ---- Gebaeude, je Feld der Zoomstufe 15 (etwa 740 m) eine Abfrage ----
    static final int HZ=15;
    List<Haus> haus(int x,int y,boolean holen){ String k=x+"_"+y; List<Haus> l=haeuser.get(k); if(l!=null||!holen) return l;
        Long s=gesperrt.get(k); if(s!=null&&MainActivity.uhr()<s||!laeuft.add(k)) return null;
        try { osm.execute(()->{ try { haeuser.put(k,hausLade(x,y)); neu.run(); } catch(Exception e){ gesperrt.put(k,MainActivity.uhr()+30000); panne(e); neu.run(); } finally { laeuft.remove(k); } }); } catch(RejectedExecutionException e){ laeuft.remove(k); }
        return null; }
    private List<Haus> hausLade(int x,int y) throws Exception { File f=new File(ordner,"haus/"+x+"_"+y); boolean da=f.exists(); byte[] d;
        if(da) d=lies(f); else { String b=String.format(Locale.ROOT,"(%.6f,%.6f,%.6f,%.6f)",KartenView.breite((y+1.0)/(1<<HZ)),KartenView.laenge(x/(double)(1<<HZ)),KartenView.breite(y/(double)(1<<HZ)),KartenView.laenge((x+1.0)/(1<<HZ)));
            d=lade("https://overpass-api.de/api/interpreter","data="+java.net.URLEncoder.encode("[out:json][timeout:20];(way[building]"+b+";relation[building]"+b+";);out geom;","UTF-8")); }
        org.json.JSONObject o=new org.json.JSONObject(new String(d,"UTF-8")); if(o.has("remark")) throw new IOException("Gebäudedienst überlastet"); org.json.JSONArray e=o.getJSONArray("elements"); List<Haus> r=new ArrayList<>();
        for(int i=0;i<e.length();i++){ org.json.JSONObject h=e.getJSONObject(i), t=h.optJSONObject("tags"); double z=zahl(t,"height"), g=zahl(t,"building:levels"); if(z<=0&&g>0) z=g*3+3;      // Stockwerke + Dach
            if(h.has("geometry")) dazu(r,h.getJSONArray("geometry"),z); else { org.json.JSONArray m=h.optJSONArray("members"); List<List<double[]>> t2=new ArrayList<>(); for(int j=0;m!=null&&j<m.length();j++){ org.json.JSONObject w=m.getJSONObject(j); if("outer".equals(w.optString("role"))&&w.has("geometry")) t2.add(linie(w.getJSONArray("geometry"))); } for(List<double[]> u:ringe(t2)) dazu(r,u,z); } }
        if(!da) sichere(f,d); return r; }
    private static double zahl(org.json.JSONObject t,String k){ if(t==null) return -1; try { return Double.parseDouble(t.optString(k,"").replace(',','.').replaceAll("[^0-9.].*","")); } catch(Exception e){ return -1; } }
    private static List<double[]> linie(org.json.JSONArray g) throws Exception { List<double[]> l=new ArrayList<>(); for(int i=0;i<g.length();i++) if(!g.isNull(i)) l.add(new double[]{g.getJSONObject(i).getDouble("lat"),g.getJSONObject(i).getDouble("lon")}); return l; }
    private static boolean gleich(double[] a,double[] b){ return Math.abs(a[0]-b[0])<1e-7&&Math.abs(a[1]-b[1])<1e-7; }
    /** Teilstuecke eines Aussenrings an ihren Enden zusammenfuegen. */
    static List<List<double[]>> ringe(List<List<double[]>> t){ List<List<double[]>> r=new ArrayList<>(); t=new ArrayList<>(t); while(!t.isEmpty()){ List<double[]> l=new ArrayList<>(t.remove(0)); boolean neu=l.size()>1; while(neu&&!gleich(l.get(0),l.get(l.size()-1))){ neu=false;
            for(int i=0;i<t.size();i++){ List<double[]> q=new ArrayList<>(t.get(i)); double[] e=l.get(l.size()-1); if(q.size()<2) continue; if(gleich(q.get(q.size()-1),e)) Collections.reverse(q); if(!gleich(q.get(0),e)) continue; l.addAll(q.subList(1,q.size())); t.remove(i); neu=true; break; } }
        if(l.size()>3&&gleich(l.get(0),l.get(l.size()-1))) r.add(l); } return r; }
    private static void dazu(List<Haus> r,org.json.JSONArray g,double z) throws Exception { dazu(r,linie(g),z); }
    private static void dazu(List<Haus> r,List<double[]> l,double z){ int n=l.size(); if(n>1&&gleich(l.get(0),l.get(n-1))) n--; if(n<3) return; Haus h=new Haus(); h.hoehe=z; h.u=l.subList(0,n).toArray(new double[0][]);
        for(double[] p:h.u){ h.s=Math.min(h.s,p[0]); h.n=Math.max(h.n,p[0]); h.w=Math.min(h.w,p[1]); h.o=Math.max(h.o,p[1]); } r.add(h); }

    // ---- Ausschnitt fuer unterwegs ----
    static final int MAX_AUSSCHNITT=900;
    /** Alle Kacheln des Ausschnitts (Weltkoordinaten 0..1) beider Ebenen: {Ebene, z, x, y}. */
    static List<int[]> ausschnitt(double x1,double y1,double x2,double y2,int ab){ List<int[]> r=new ArrayList<>(); for(int l=0;l<2;l++) for(int z=Math.max(10,ab);z<=MAXZ[l];z++){ int n=1<<z; for(int x=(int)(x1*n);x<=(int)(x2*n);x++) for(int y=(int)(y1*n);y<=(int)(y2*n);y++){ r.add(new int[]{l,z,x,y}); if(r.size()>MAX_AUSSCHNITT) return r; } } return r; }
    /** Laedt die Liste auf die Platte; meldet {fertig, Fehler, gesamt}. */
    void speichere(List<int[]> l,List<int[]> felder,java.util.function.Consumer<int[]> stand){ new Thread(()->{ ExecutorService p=Executors.newFixedThreadPool(4); java.util.concurrent.atomic.AtomicInteger ok=new java.util.concurrent.atomic.AtomicInteger(), aus=new java.util.concurrent.atomic.AtomicInteger(); int n=l.size()+felder.size();
            for(int[] k:l) p.execute(()->{ if(aus.get()>25){ aus.incrementAndGet(); return; } File f=datei(k[0],k[1],k[2],k[3]); try { if(!f.exists()) sichere(f,lade(url(k[0],k[1],k[2],k[3]),null)); ok.incrementAndGet(); } catch(Exception e){ aus.incrementAndGet(); } });
            for(int[] k:felder) osm.execute(()->{ String s=k[0]+"_"+k[1]; try { if(!haeuser.containsKey(s)) haeuser.put(s,hausLade(k[0],k[1])); ok.incrementAndGet(); } catch(Exception e){ aus.incrementAndGet(); } });
            p.shutdown(); while(ok.get()+aus.get()<n){ stand.accept(new int[]{ok.get(),aus.get(),n}); try{ Thread.sleep(500); }catch(InterruptedException e){ return; } }
            stand.accept(new int[]{ok.get(),aus.get(),n}); },"karte-speichern").start(); }
}

/** Verschieb- und zoombare Karte. Weltkoordinaten 0..1 (Web-Mercator), Zoom in Geraetepixeln: Welt = 256*2^zoom breit. */
final class KartenView extends View {
    interface Gast { void tipp(double la,double lo); void male(Canvas c,Paint p); int griff(float x,float y); void zieh(int g,double la,double lo); void los(); }
    static double wx(double lo){ return (lo+180)/360; } static double wy(double la){ double s=Math.sin(Math.toRadians(la)); return 0.5-Math.log((1+s)/(1-s))/(4*Math.PI); }
    static double laenge(double x){ return x*360-180; } static double breite(double y){ return Math.toDegrees(Math.atan(Math.sinh(Math.PI*(1-2*y)))); }

    final Kartendaten daten; final Gast gast; final float d; private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG); Runnable beiZug; /** Beginn der Quellenangabe in dp, wenn sie oben steht */ float quelleX=96, /** Abstand des Massstabs vom rechten Rand in dp */ massX=14; /** ohne Massstab und Quelle: die winzige Karte am Handy, beides steht in der grossen */ boolean knapp=false;
    double mx=wx(13.3762), my=wy(52.5186), zoom=17; int ebene=Kartendaten.LUFT;
    KartenView(Context c,Kartendaten k,Gast g){ super(c); setDefaultFocusHighlightEnabled(false); daten=k; gast=g; d=getResources().getDisplayMetrics().density; setBackgroundColor(0xffdfe3e6); }
    double welt(){ return 256*Math.pow(2,zoom); }
    float px(double lo){ return (float)((wx(lo)-mx)*welt()+getWidth()/2.0); } float py(double la){ return (float)((wy(la)-my)*welt()+getHeight()/2.0); }
    double lo(float x){ return laenge(mx+(x-getWidth()/2.0)/welt()); } double la(float y){ return breite(my+(y-getHeight()/2.0)/welt()); }
    /** Bildpunkte je Meter in der Kartenmitte. */
    double jeMeter(){ return welt()/(2*Math.PI*6378137*Math.cos(Math.toRadians(breite(my)))); }
    void hin(double la,double lo,double z){ mx=wx(lo); my=wy(la); zoom=Math.max(6,Math.min(21.5,z)); invalidate(); }

    // ---- Zeichnen ----
    @Override protected void onDraw(Canvas c){
        boolean luft=ebene==Kartendaten.LUFT&&zoom>=12.5; ebene(c,luft?Kartendaten.LUFT:Kartendaten.KARTE); gast.male(c,p); if(!knapp) massstab(c,luft); }
    private void ebene(Canvas c,int l){ int z=Math.max(5,Math.min(Kartendaten.MAXZ[l],(int)Math.round(zoom-(l==Kartendaten.LUFT?1:0.45)))), n=1<<z; double g=welt()/n, x0=mx*n-getWidth()/2.0/g, y0=my*n-getHeight()/2.0/g; int x2=(int)Math.floor(x0+getWidth()/g), y2=(int)Math.floor(y0+getHeight()/g);
        for(int y=Math.max(0,(int)Math.floor(y0));y<=y2&&y<n;y++) for(int x=Math.max(0,(int)Math.floor(x0));x<=x2&&x<n;x++){ RectF r=new RectF((float)((x-x0)*g),(float)((y-y0)*g),(float)((x+1-x0)*g)+0.5f,(float)((y+1-y0)*g)+0.5f);
            if(l==Kartendaten.LUFT&&daten.ohneBild(z,x,y)){ kachel(c,Kartendaten.KARTE,z,x,y,r); continue; } kachel(c,l,z,x,y,r); } }
    private void kachel(Canvas c,int l,int z,int x,int y,RectF r){ p.setStyle(Paint.Style.FILL); p.setColor(0xffffffff); p.setAlpha(255);
        for(int h=0;h<=6&&z-h>=0;h++){ Bitmap b=daten.hol(l,z-h,x>>h,y>>h,h==0); if(b==null) continue; int t=1<<h; float s=b.getWidth()/(float)t; Rect q=new Rect((int)((x&(t-1))*s),(int)((y&(t-1))*s),(int)Math.ceil(((x&(t-1))+1)*s),(int)Math.ceil(((y&(t-1))+1)*s)); c.drawBitmap(b,q,r,p); return; } }
    private void massstab(Canvas c,boolean luft){ double je=jeMeter(); int[] w={1,2,5,10,20,50,100,200,500,1000,2000,5000,10000,50000}; int m=w[0]; for(int v:w) if(v*je<=110*d) m=v; float b=(float)(m*je), x=getWidth()-massX*d, y=getHeight()-12*d;
        String q=luft?"© LGLN (2026) CC BY 4.0 · © OpenStreetMap":"© basemap.de / BKG (2026) CC BY 4.0 · © OpenStreetMap"; boolean o=getHeight()<450*d; float qx=(o?quelleX:14)*d, qy=o?14*d:y; p.setStyle(Paint.Style.FILL); p.setTypeface(Typeface.DEFAULT); p.setTextSize(9.5f*d); p.setColor(0x80101418); if(!luft) c.drawRoundRect(qx-5*d,qy-10*d,qx+p.measureText(q)+5*d,qy+4*d,4*d,4*d,p); if(!luft) c.drawRoundRect(x-Math.max(b,34*d)-5*d,y-18*d,x+5*d,y+5*d,4*d,4*d,p);
        p.setTypeface(Schrift.FETT); p.setTextSize(11*d); p.setTextAlign(Paint.Align.RIGHT); p.setShadowLayer(3*d,0,0,0xe6000000); p.setColor(0xffffffff);
        c.drawText(m<1000?m+" m":m/1000+" km",x,y-6*d,p); c.drawRect(x-b,y-1*d,x,y+1*d,p); p.setTextSize(9.5f*d); p.setTypeface(Typeface.DEFAULT); p.setTextAlign(Paint.Align.LEFT); c.drawText(q,qx,qy,p); p.clearShadowLayer(); }

    // ---- Finger ----
    private float ax, ay, sx, sy, sp; private int griff=-1; private boolean tipp; private int finger=0;
    @Override public boolean onTouchEvent(MotionEvent e){ int a=e.getActionMasked(), n=e.getPointerCount(); if(a==MotionEvent.ACTION_CANCEL){ if(griff>=0) gast.los(); griff=-1; tipp=false; finger=0; return true; }
        int weg=a==MotionEvent.ACTION_POINTER_UP||a==MotionEvent.ACTION_UP?e.getActionIndex():-1; float x=0,y=0; int k=0; for(int i=0;i<n;i++) if(i!=weg){ x+=e.getX(i); y+=e.getY(i); k++; }
        if(k==0){ if(griff>=0) gast.los(); else if(tipp) gast.tipp(la(sy),lo(sx)); griff=-1; tipp=false; finger=0; return true; } x/=k; y/=k; float w=0; for(int i=0;i<n;i++) if(i!=weg) w+=Math.hypot(e.getX(i)-x,e.getY(i)-y)/k;
        if(a==MotionEvent.ACTION_DOWN){ sx=x; sy=y; tipp=true; griff=gast.griff(x,y); }
        if(k!=finger){ if(k>1){ tipp=false; if(griff>=0){ gast.los(); griff=-1; } } ax=x; ay=y; sp=w; finger=k; return true; }
        if(tipp&&Math.hypot(x-sx,y-sy)>10*d) tipp=false; if(tipp) return true;
        if(griff>=0){ gast.zieh(griff,la(y),lo(x)); invalidate(); return true; }
        mx-=(x-ax)/welt(); my-=(y-ay)/welt();
        if(k>1&&sp>10&&w>10){ double fx=mx+(x-getWidth()/2.0)/welt(), fy=my+(y-getHeight()/2.0)/welt(); zoom=Math.max(6,Math.min(21.5,zoom+Math.log(w/sp)/Math.log(2))); mx=fx-(x-getWidth()/2.0)/welt(); my=fy-(y-getHeight()/2.0)/welt(); }
        mx=Math.max(0,Math.min(1,mx)); my=Math.max(0,Math.min(1,my)); ax=x; ay=y; sp=w; if(beiZug!=null) beiZug.run(); invalidate(); return true; }
}
