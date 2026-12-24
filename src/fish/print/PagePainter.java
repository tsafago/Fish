package fish.print;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.util.List;

/**
 * Draws one page of screens: text in a fixed grid, underlines, column separators, and a thin outline around
 * each area the screen shows in reverse video. It never fills an area, so the paper stays white whatever the
 * screen's colors are.
 */
public final class PagePainter {
    private PagePainter() {}
    private static final String[] GLYPHS=new String[0x250];

    /** {@code g} is in points with its origin at the top left corner of the printable area. */
    public static void paint(Graphics2D g,PrintLayout.Page page,List<ScreenSnapshot> shots,boolean monochrome) {
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        for (PrintLayout.Block block:page.blocks()) paint(g,block,shots.get(block.shot()),monochrome);
    }

    /** The color a cell is printed in: black, or its own color made dark enough to read on white. */
    public static int ink(ScreenSnapshot shot,int cell,boolean monochrome) {
        return monochrome ? 0 : onWhite(shot.paper()[shot.ink()[cell]&15]);
    }

    private static void paint(Graphics2D g,PrintLayout.Block block,ScreenSnapshot shot,boolean monochrome) {
        ScreenSnapshot.Face face=shot.face();
        double cell=block.cellWidth(),line=block.cellHeight();
        // The largest size at which a character fits its cell both ways; it sits in the middle of whatever is left.
        double size=Math.min(cell/face.advance(),line/face.height());
        Font font=shot.font().deriveFont((float)size);
        g.setFont(font);
        double inset=(cell-face.advance()*size)/2,baseline=(line-face.height()*size)/2+face.ascent()*size;
        double rule=Math.max(0.35,size*0.055);
        Color[] colors=new Color[16];
        for (int row=0;row<shot.rows();row++) {
            double top=block.y()+row*line;
            int underlined=-1;
            for (int col=0;col<=shot.cols();col++) {
                int at=row*shot.cols()+col;
                boolean inside=col<shot.cols();
                int marks=inside ? shot.marks()[at] : 0,ink=inside ? shot.ink()[at]&15 : -1;
                // A run of underline ends where the mark stops or the color changes.
                if (underlined>=0 && ((marks&ScreenSnapshot.UNDERLINE)==0 || ink!=(shot.ink()[row*shot.cols()+underlined]&15))) {
                    g.setColor(color(colors,shot,row*shot.cols()+underlined,monochrome));
                    double y=Math.min(top+baseline+size*0.12,top+line-rule);
                    g.fill(new Rectangle2D.Double(block.x()+underlined*cell,y,(col-underlined)*cell,rule));
                    underlined=-1;
                }
                if (!inside) break;
                if (underlined<0 && (marks&ScreenSnapshot.UNDERLINE)!=0) underlined=col;
                double left=block.x()+col*cell;
                char c=shot.text()[at];
                if (c>' ' || (marks&ScreenSnapshot.COLUMN_SEPARATOR)!=0) g.setColor(color(colors,shot,at,monochrome));
                if ((marks&ScreenSnapshot.COLUMN_SEPARATOR)!=0)
                    g.fill(new Rectangle2D.Double(left,top+line-line*0.16,rule,line*0.16));
                if (c>' ') g.drawString(glyph(c),(float)(left+inset),(float)(top+baseline));
            }
        }
        outline(g,block,shot,colors,monochrome,rule);
    }

    private static boolean reversed(ScreenSnapshot shot,int row,int col,int ink) {
        if (row<0 || col<0 || row>=shot.rows() || col>=shot.cols()) return false;
        int at=row*shot.cols()+col;
        return (shot.marks()[at]&ScreenSnapshot.REVERSE)!=0 && (shot.ink()[at]&15)==ink;
    }

    /** A line along every edge where reverse video of one color meets anything else: the area's outline, with nothing inside it. */
    private static void outline(Graphics2D g,PrintLayout.Block block,ScreenSnapshot shot,Color[] colors,boolean monochrome,double rule) {
        double cell=block.cellWidth(),line=block.cellHeight();
        for (int row=0;row<shot.rows();row++) {
            double top=block.y()+row*line;
            // Along the top and the bottom of the row, an edge runs for as long as it stays an edge of the same color.
            for (int side=-1;side<=1;side+=2) {
                int start=-1,ink=-1;
                for (int col=0;col<=shot.cols();col++) {
                    int here=col<shot.cols() && (shot.marks()[row*shot.cols()+col]&ScreenSnapshot.REVERSE)!=0 ? shot.ink()[row*shot.cols()+col]&15 : -1;
                    boolean edge=here>=0 && !reversed(shot,row+side,col,here);
                    if (start>=0 && (!edge || here!=ink)) {
                        g.setColor(color(colors,shot,row*shot.cols()+start,monochrome));
                        g.fill(new Rectangle2D.Double(block.x()+start*cell,side<0 ? top : top+line-rule,(col-start)*cell,rule));
                        start=-1;
                    }
                    if (edge && start<0) { start=col; ink=here; }
                }
            }
            for (int col=0;col<shot.cols();col++) {
                int at=row*shot.cols()+col;
                if ((shot.marks()[at]&ScreenSnapshot.REVERSE)==0) continue;
                int ink=shot.ink()[at]&15;
                boolean left=!reversed(shot,row,col-1,ink),right=!reversed(shot,row,col+1,ink);
                if (!left && !right) continue;
                g.setColor(color(colors,shot,at,monochrome));
                if (left) g.fill(new Rectangle2D.Double(block.x()+col*cell,top,rule,line));
                if (right) g.fill(new Rectangle2D.Double(block.x()+(col+1)*cell-rule,top,rule,line));
            }
        }
    }

    private static Color color(Color[] cache,ScreenSnapshot shot,int cell,boolean monochrome) {
        if (monochrome) return Color.BLACK;
        int index=shot.ink()[cell]&15;
        if (cache[index]==null) cache[index]=new Color(onWhite(shot.paper()[index]));
        return cache[index];
    }

    private static String glyph(char c) {
        if (c>=GLYPHS.length) return String.valueOf(c);
        String text=GLYPHS[c];
        if (text==null) GLYPHS[c]=text=String.valueOf(c);
        return text;
    }

    /**
     * A color as it reads on white paper. One with next to no color of its own, the white or grey of a screen,
     * is printed black; any other keeps its hue and is darkened until it meets 4.5:1 against white.
     */
    public static int onWhite(int rgb) {
        int r=rgb>>16&255,gr=rgb>>8&255,b=rgb&255;
        int max=Math.max(r,Math.max(gr,b)),min=Math.min(r,Math.min(gr,b));
        if (max==0 || (max-min)/(double)max<0.18) return 0;
        if (contrastOnWhite(r,gr,b)>=4.5) return rgb&0xffffff;
        double low=0,high=1;
        for (int i=0;i<16;i++) {
            double middle=(low+high)/2;
            if (contrastOnWhite(r*middle,gr*middle,b*middle)>=4.5) low=middle; else high=middle;
        }
        return (int)Math.floor(r*low)<<16 | (int)Math.floor(gr*low)<<8 | (int)Math.floor(b*low);
    }

    /** WCAG contrast of a color, given as 0-255 channels, against white. */
    public static double contrastOnWhite(double r,double g,double b) {
        return 1.05/(0.2126*linear(r)+0.7152*linear(g)+0.0722*linear(b)+0.05);
    }
    private static double linear(double channel) {
        double value=channel/255.0;
        return value<=0.03928 ? value/12.92 : Math.pow((value+0.055)/1.055,2.4);
    }
}
