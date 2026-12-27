import java.awt.*;import java.awt.geom.*;import java.awt.image.*;import java.io.*;import javax.imageio.ImageIO;
/** Logo, icone et banniere a partir de l'embleme du jeu. Usage : java Images.java embleme_tenza.png app/src/main/res */
public class Images {
  static BufferedImage box(BufferedImage s){int x0=s.getWidth(),y0=s.getHeight(),x1=0,y1=0;for(int y=0;y<s.getHeight();y++)for(int x=0;x<s.getWidth();x++)if((s.getRGB(x,y)>>>24)>12){x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=Math.max(y1,y);}return s.getSubimage(x0,y0,x1-x0+1,y1-y0+1);}
  static BufferedImage fit(BufferedImage s,int w){int h=Math.round(w*(float)s.getHeight()/s.getWidth());while(s.getWidth()>w*2)s=scale(s,s.getWidth()/2,s.getHeight()/2);return scale(s,w,h);}
  static BufferedImage scale(BufferedImage s,int w,int h){BufferedImage o=new BufferedImage(w,h,2);Graphics2D g=o.createGraphics();g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);g.drawImage(s,0,0,w,h,null);return o;}
  static void save(BufferedImage i,File f)throws Exception{f.getParentFile().mkdirs();ImageIO.write(i,"png",f);System.out.println(f+" "+i.getWidth()+"x"+i.getHeight()+" "+f.length());}
  static BufferedImage tile(BufferedImage logo,int w,int h,int lw,float round,boolean ring){BufferedImage o=new BufferedImage(w,h,2);Graphics2D g=o.createGraphics();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
    g.setPaint(new GradientPaint(0,0,new Color(0x040b19),0,h,new Color(0x0b2b4d)));Shape s=new RoundRectangle2D.Float(0,0,w,h,round,round);g.fill(s);g.setClip(s);
    if(ring){float r=h*.44f;g.setColor(new Color(0x9922d3ee,true));g.setStroke(new BasicStroke(h*.014f));g.draw(new Ellipse2D.Float(w/2f-r,h/2f-r,2*r,2*r));g.setStroke(new BasicStroke(h*.006f));for(int i=1;i<4;i++){float q=r*(1-.07f*i);g.setColor(new Color(0x10,0xe3,0x9a,90-20*i));g.draw(new Ellipse2D.Float(w/2f-q,h/2f-q,2*q,2*q));}}
    BufferedImage l=fit(logo,lw);g.drawImage(l,(w-l.getWidth())/2,(h-l.getHeight())/2,null);return o;}
  public static void main(String[] a)throws Exception{BufferedImage s=box(ImageIO.read(new File(a[0])));File r=new File(a[1]);System.out.println(s.getWidth()+"x"+s.getHeight());
    save(fit(s,680),new File(r,"drawable-nodpi/embleme_tenza.png"));
    BufferedImage f=new BufferedImage(432,432,2);BufferedImage l=fit(s,270);f.createGraphics().drawImage(l,(432-l.getWidth())/2,(432-l.getHeight())/2,null);save(f,new File(r,"drawable-nodpi/icone_avant.png"));
    save(tile(s,320,180,250,0,true),new File(r,"drawable-xhdpi/banner.png"));
    String[] d={"mdpi","hdpi","xhdpi","xxhdpi","xxxhdpi"};int[] z={48,72,96,144,192};for(int i=0;i<5;i++)save(tile(s,z[i],z[i],z[i]*9/10,z[i]*.36f,false),new File(r,"mipmap-"+d[i]+"/ic_launcher.png"));}
}
