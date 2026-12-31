package de.mini4k.bruecke;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Missionen mit anderen Programmen tauschen (seit 5.4): KML-Linien und Litchi-CSV lesen und schreiben. Ohne Android, damit es am PC pruefbar ist.
 *  Punkte immer als {Breite, Laenge, Hoehe, Tempo, Kameraneigung}; NaN = keine Angabe. */
final class Tausch {
    static final String KOPF="latitude,longitude,altitude(m),heading(deg),curvesize(m),rotationdir,gimbalmode,gimbalpitchangle";
    /** Punkte aus dem Text einer Datei, oder null, wenn es weder KML noch Litchi-CSV ist. */
    static List<double[]> lies(String t) throws Exception {
        if(t.contains("<kml")||t.contains("<coordinates")) return kml(t);
        int z=t.indexOf('\n'); String kopf=(z<0?t:t.substring(0,z)).toLowerCase(Locale.ROOT); if(kopf.contains("latitude")&&kopf.contains("longitude")) return csv(t);
        return null; }

    private static List<double[]> kml(String t) throws Exception {
        List<double[]> beste=new ArrayList<>(), einzeln=new ArrayList<>(); Matcher m=Pattern.compile("<coordinates>([^<]*)</coordinates>").matcher(t);
        while(m.find()){ List<double[]> l=new ArrayList<>(); for(String s:m.group(1).trim().split("\\s+")){ if(s.isEmpty()) continue; String[] k=s.split(","); if(k.length<2) throw new Exception("Koordinate unlesbar: "+s);
                l.add(new double[]{Double.parseDouble(k[1]),Double.parseDouble(k[0]),k.length>2&&Double.parseDouble(k[2])>0?Double.parseDouble(k[2]):Double.NaN,Double.NaN,Double.NaN}); }
            if(l.size()==1) einzeln.add(l.get(0)); else if(l.size()>beste.size()) beste=l; }          // die laengste Linie; ohne Linie die einzelnen Marken der Reihe nach
        List<double[]> r=beste.size()>=2?beste:einzeln; if(r.size()<2) throw new Exception("keine Linie mit mindestens zwei Punkten gefunden"); return r; }

    private static List<double[]> csv(String t) throws Exception {
        String[] zeilen=t.split("\\r?\\n"); String[] k=zeilen[0].toLowerCase(Locale.ROOT).split(","); int la=-1,lo=-1,h=-1,v=-1,gm=-1,gp=-1;
        for(int i=0;i<k.length;i++){ String n=k[i].trim(); if(n.equals("latitude")) la=i; else if(n.equals("longitude")) lo=i; else if(n.startsWith("altitude(")) h=i; else if(n.startsWith("speed")) v=i; else if(n.equals("gimbalmode")) gm=i; else if(n.equals("gimbalpitchangle")) gp=i; }
        if(la<0||lo<0) throw new Exception("Spalten latitude und longitude fehlen"); List<double[]> r=new ArrayList<>();
        for(int z=1;z<zeilen.length;z++){ if(zeilen[z].trim().isEmpty()) continue; String[] s=zeilen[z].split(","); if(s.length<=Math.max(la,lo)) throw new Exception("Zeile "+(z+1)+" ist zu kurz");
            double tempo=v>=0&&v<s.length?zahl(s[v]):Double.NaN, nei=gp>=0&&gp<s.length&&gm>=0&&gm<s.length&&zahl(s[gm])==2?zahl(s[gp]):Double.NaN;      // gimbalmode 2 = Winkel anfahren
            r.add(new double[]{Double.parseDouble(s[la].trim()),Double.parseDouble(s[lo].trim()),h>=0&&h<s.length?zahl(s[h]):Double.NaN,tempo>0?tempo:Double.NaN,nei}); }
        if(r.size()<2) throw new Exception("weniger als zwei Punkte"); return r; }
    private static double zahl(String s){ try { return Double.parseDouble(s.trim()); } catch(NumberFormatException e){ return Double.NaN; } }

    /** wp = {Breite, Laenge, Hoehe, Blick, Tempo, Neigung} wie im Plan. */
    static String kml(double[][] wp,String name){ StringBuilder b=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>").append(name).append("</name>\n<Placemark><name>").append(name).append("</name><LineString><altitudeMode>relativeToGround</altitudeMode><coordinates>\n");
        for(double[] w:wp) b.append(String.format(Locale.ROOT,"%.7f,%.7f,%.1f\n",w[1],w[0],w[2])); b.append("</coordinates></LineString></Placemark>\n");
        for(int i=0;i<wp.length;i++) b.append(String.format(Locale.ROOT,"<Placemark><name>%d</name><Point><altitudeMode>relativeToGround</altitudeMode><coordinates>%.7f,%.7f,%.1f</coordinates></Point></Placemark>\n",i+1,wp[i][1],wp[i][0],wp[i][2]));
        return b.append("</Document></kml>\n").toString(); }

    static String litchi(double[][] wp,boolean foto,double tempo){ StringBuilder b=new StringBuilder(KOPF); for(int i=1;i<=15;i++) b.append(",actiontype").append(i).append(",actionparam").append(i);
        b.append(",altitudemode,speed(m/s),poi_latitude,poi_longitude,poi_altitude(m),poi_altitudemode,photo_timeinterval,photo_distinterval\n");
        for(double[] w:wp){ boolean nei=w.length>5&&!Double.isNaN(w[5]); double kurs=Double.isNaN(w[3])?0:(w[3]+360)%360, v=w.length>4&&w[4]>0?w[4]:tempo;
            b.append(String.format(Locale.ROOT,"%.7f,%.7f,%.1f,%.0f,0,0,%d,%.0f",w[0],w[1],w[2],kurs,nei?2:0,nei?w[5]:0)); for(int i=1;i<=15;i++) b.append(i==1&&foto?",1,0":",-1,0");
            b.append(String.format(Locale.ROOT,",0,%.1f,0,0,0,0,-1,-1\n",v)); }
        return b.toString(); }
}
