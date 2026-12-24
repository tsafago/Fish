package fish.print;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.geom.Rectangle2D;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What one pane displays, cell by cell, at the moment printing was asked for. It holds only what is shown:
 * a cell the host marked non-display, such as a password, is a space here exactly as it is on screen.
 *
 * @param name   the pane's profile name; it names the print job and is never drawn
 * @param text   one character per cell, a space where nothing is displayed
 * @param ink    per cell, which of the sixteen {@code paper} colors the cell is drawn in
 * @param marks  per cell, any of {@link #UNDERLINE}, {@link #COLUMN_SEPARATOR}, {@link #REVERSE}
 * @param paper  the pane's palette as it goes on white paper, as RGB; entry 0 is the paper itself
 * @param font   the terminal font Fish is using
 * @param place  where the grid sits in the Fish window, for printing panes as they are arranged; null when unknown
 */
public record ScreenSnapshot(String name,int rows,int cols,char[] text,byte[] ink,byte[] marks,int[] paper,Font font,Rectangle2D place) {
    public static final int UNDERLINE=1,COLUMN_SEPARATOR=2,REVERSE=4;

    public ScreenSnapshot {
        if (rows<1 || cols<1 || text.length!=rows*cols || ink.length!=text.length || marks.length!=text.length || paper.length!=16)
            throw new IllegalArgumentException("A screen snapshot needs one entry per cell and sixteen colors.");
    }

    /** A font's cell at a size of one point: how far a character advances, the line's height and where the baseline is. */
    public record Face(double advance,double height,double ascent) {
        private static final Map<Font,Face> KNOWN=new ConcurrentHashMap<>();
        private static final FontRenderContext CONTEXT=new FontRenderContext(null,true,true);
        public static Face of(Font font) {
            return KNOWN.computeIfAbsent(font,face -> {
                Font large=face.deriveFont(100f);
                LineMetrics line=large.getLineMetrics("M",CONTEXT);
                return new Face(large.getStringBounds("M",CONTEXT).getWidth()/100,line.getHeight()/100.0,line.getAscent()/100.0);
            });
        }
    }

    public Face face() { return Face.of(font); }
    /** How many times taller than wide one cell is. */
    public double aspect() { Face face=face(); return face.height()/face.advance(); }
}
