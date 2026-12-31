package de.mini4k.bruecke;

import java.util.ArrayList;
import java.util.List;

/** Zerlegt den rohen Videostrom (USB-Kanal 4a57) in ganze Bilder. DJI schliesst jedes Bild mit einer SEI ab.
 *  Ohne DJI Fly sendet die Drohne H.264, nach DJI Fly auch H.265; erkannt wird das am Bildtrenner (09 bzw. 46).
 *  H.264 kommt ohne IDR, nur mit streifenweiser Auffrischung (~alle 8 s, SPS/PPS davor, nach 9 Bildern vollstaendig).
 *  Damit Decoder trotzdem anfangen, bekommt so ein Bild einen Vorspann: SPS, PPS und ein selbst erzeugtes graues IDR-Bild. */
final class BildTeiler {
    static final class Bild { byte[] daten, vorspann; boolean schluessel, h264; /** Ankunft in der App, ms */ long an; }
    static final byte[] SPS264=hex("67640028acb402802dd80b501010"), PPS264=hex("68ee3a30");
    static final byte[] IDR264=hex("00000001658884fffec3db54a78bfd7e43b88b54214a70000003000003000003000003015d44587d34000003018100034c000ae8002360009d000360"
        +"0011c0005f0002f000110000880000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000"
        +"030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000030000"
        +"030000030000030000030000030000030202");
    private static byte[] hex(String s){ byte[] b=new byte[s.length()/2]; for(int i=0;i<b.length;i++) b[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16); return b; }
    private boolean h264=false; private int spsPos=-1, ppsPos=-1, scheibePos=-1;
    private byte[] buf=new byte[1<<16]; private int len=0, scan=0;
    private int letzterNal=-1, letzterPos=0; private boolean hatTeil=false, hatSchluessel=false, hatVps=false, hatSps=false, hatPps=false; private boolean geloggt=false;
    /** Wohin Diagnosezeilen gehen (am Geraet ins Flugprotokoll); null = nirgends. So bleibt die Klasse ohne Android pruefbar. */ static volatile java.util.function.Consumer<String> diag;
    private static String hex(byte[] d,int n){ StringBuilder b=new StringBuilder(); for(int i=0;i<n;i++) b.append(String.format("%02x",d[i]&255)); return b.toString(); }

    /** Diagnose: Bytes, Bilder, Schluesselbilder und gesehene NAL-Typen (Bitmaske). */
    volatile long bytes=0, typen=0; volatile int bilder=0, schluessel=0;
    List<Bild> rein(byte[] d,int off,int n){
        List<Bild> aus=new ArrayList<>();
        if(len+n>(4<<20)) zurueck();
        if(len+n>buf.length) buf=java.util.Arrays.copyOf(buf,Math.max(buf.length*2,len+n));
        System.arraycopy(d,off,buf,len,n); len+=n; bytes+=n;
        while(scan+3<len){
            if(buf[scan]!=0||buf[scan+1]!=0||buf[scan+2]!=1){ scan++; continue; }
            int kopf=buf[scan+3]&0xff;
            if(kopf==0x09 && !h264 || kopf==0x46 && h264){ if(hatTeil){ aus.add(schneide(scan>0&&buf[scan-1]==0?scan-1:scan)); h264=!h264; continue; } h264=!h264; hatSchluessel=hatVps=hatSps=hatPps=false; }
            if(h264){
                int t=kopf&31; boolean teil=t==1||t==5;
                if(hatTeil && !teil && t!=6){ aus.add(schneide(scan>0&&buf[scan-1]==0?scan-1:scan)); continue; }
                if(teil && !hatTeil){ hatTeil=true; scheibePos=scan; }
                if(t==7) spsPos=scan; if(t==8) ppsPos=scan; if(t==5) hatSchluessel=true;
                letzterNal=t==6?40:t; letzterPos=scan; typen|=1L<<t; scan+=4; continue;
            }
            int t=(kopf>>1)&63;
            if(hatTeil && t>=32 && t!=40){ int s=scan; if(s>0&&buf[s-1]==0) s--; aus.add(schneide(s)); continue; }
            typen|=1L<<t;
            if(t<32) hatTeil=true;
            if(t>=16&&t<=21) hatSchluessel=true;
            if(t==32) hatVps=true; if(t==33) hatSps=true; if(t==34) hatPps=true;
            letzterNal=t; letzterPos=scan; scan+=4;
        }
        // SEI vollstaendig am Blockende: Bild sofort abgeben statt auf das naechste zu warten
        if(hatTeil && letzterNal==40 && len-letzterPos>=(h264?32:33)) aus.add(schneide(len));
        return aus;
    }
    private Bild schneide(int bis){
        Bild b=new Bild(); b.daten=java.util.Arrays.copyOf(buf,bis); b.h264=h264; b.schluessel=h264?spsPos>=0&&ppsPos>spsPos&&scheibePos>ppsPos:hatVps&&(hatSchluessel||hatSps&&hatPps);
        if(h264&&b.schluessel&&!hatSchluessel&&gleich(b.daten,spsPos+3,SPS264)&&gleich(b.daten,ppsPos+3,PPS264)){
            b.vorspann=new byte[scheibePos-spsPos+IDR264.length]; System.arraycopy(b.daten,spsPos,b.vorspann,0,scheibePos-spsPos); System.arraycopy(IDR264,0,b.vorspann,scheibePos-spsPos,IDR264.length); }
        if(!h264&&b.schluessel&&!geloggt){ geloggt=true; java.util.function.Consumer<String> q=diag; if(q!=null) q.accept("H265KOPF len="+b.daten.length+" d="+hex(b.daten,Math.min(176,b.daten.length))); }   // DIAG: DJIs echte VPS/SPS/PPS einmal mitschreiben
        spsPos=ppsPos=scheibePos=-1; bilder++; if(b.schluessel) schluessel++;
        System.arraycopy(buf,bis,buf,0,len-bis); len-=bis; scan=0; letzterNal=-1; letzterPos=0; hatTeil=hatSchluessel=hatVps=hatSps=hatPps=false;
        return b;
    }
    private static boolean gleich(byte[] d,int o,byte[] m){ if(o+m.length>d.length) return false; for(int i=0;i<m.length;i++) if(d[o+i]!=m[i]) return false; return true; }
    private void zurueck(){ len=scan=0; spsPos=ppsPos=scheibePos=-1; letzterNal=-1; hatTeil=hatSchluessel=hatVps=hatSps=hatPps=false; }
}
