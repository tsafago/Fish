package fish.print;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Where each pane's grid goes on each page. Pure arithmetic in points (1/72 inch), measured from the top left
 * corner of the printable area; it draws nothing and knows no printer.
 */
public final class PrintLayout {
    private PrintLayout() {}
    /** A sheet of paper and the part of it that can be printed on, in points. */
    public record Sheet(double paperWidth,double paperHeight,double x,double y,double width,double height) {
        /** Fish's own margin: 0.4 inch, or whatever more the printer needs. */
        public static final double MARGIN=28.8;
        /** US Letter with Fish's margin: what is assumed until a printer has said what it holds. */
        public static Sheet letter(boolean landscape) {
            double w=landscape ? 792 : 612,h=landscape ? 612 : 792;
            return new Sheet(w,h,MARGIN,MARGIN,w-2*MARGIN,h-2*MARGIN);
        }
    }
    /** One pane's grid on a page: its top left corner and the size of one cell. */
    public record Block(int shot,double x,double y,double cellWidth,double cellHeight) {}
    public record Page(List<Block> blocks) {}

    /** Space between panes that share a page. */
    static final double GAP=18;
    /** A cell is never wider than this, about a 16 point font, however large the paper. */
    static final double MAX_CELL=9.6;
    /** Panes share a sheet only while a cell stays at least this wide, about a 6.5 point font. */
    static final double MIN_SHARED_CELL=4.0;
    /** A sheet is divided into at most this many columns, and this many rows. */
    private static final int MAX_SHARE=4;

    public static List<Page> pages(List<ScreenSnapshot> shots,PrintOptions options,double width,double height) {
        if (shots.isEmpty() || width<=0 || height<=0) return List.of();
        return switch (shots.size()==1 ? PrintOptions.Arrangement.ONE_PER_PAGE : options.arrangement()) {
            case ONE_PER_PAGE -> single(shots,options.center(),width,height);
            case SEVERAL_PER_PAGE -> several(shots,options.center(),width,height);
            case AS_ARRANGED -> arranged(shots,options.center(),width,height);
        };
    }

    /** The widest cell at which the whole grid fits a space. */
    private static double fit(ScreenSnapshot shot,double width,double height) {
        return Math.min(MAX_CELL,Math.min(width/shot.cols(),height/(shot.rows()*shot.aspect())));
    }

    private static List<Page> single(List<ScreenSnapshot> shots,boolean center,double width,double height) {
        List<Page> pages=new ArrayList<>();
        for (int i=0;i<shots.size();i++) {
            ScreenSnapshot shot=shots.get(i);
            double cell=fit(shot,width,height),line=cell*shot.aspect();
            double x=center ? (width-cell*shot.cols())/2 : 0,y=center ? (height-line*shot.rows())/2 : 0;
            pages.add(new Page(List.of(new Block(i,x,y,cell,line))));
        }
        return pages;
    }

    /**
     * Panes follow one another across and down the sheet, each in an equal share of it. Of the ways to divide a
     * sheet that keep every pane readable, the one that needs the fewest sheets is used; among those, the one
     * with the largest text, and then the one with fewer columns.
     */
    private static List<Page> several(List<ScreenSnapshot> shots,boolean center,double width,double height) {
        int count=shots.size(),bestColumns=1,bestRows=1;
        double bestCell=-1;
        int bestSheets=Integer.MAX_VALUE;
        for (int rows=1;rows<=MAX_SHARE;rows++) for (int columns=1;columns<=MAX_SHARE;columns++) {
            // A share nobody would use only makes the others smaller.
            if ((columns>1 && (columns-1)*rows>=count) || (rows>1 && columns*(rows-1)>=count)) continue;
            double smallest=Double.MAX_VALUE;
            for (ScreenSnapshot shot:shots)
                smallest=Math.min(smallest,fit(shot,(width-(columns-1)*GAP)/columns,(height-(rows-1)*GAP)/rows));
            if (columns*rows>1 && smallest<MIN_SHARED_CELL) continue;
            int sheets=(count+columns*rows-1)/(columns*rows);
            if (sheets<bestSheets || (sheets==bestSheets && smallest>bestCell+1e-9)) {
                bestSheets=sheets; bestCell=smallest; bestColumns=columns; bestRows=rows;
            }
        }
        double slotWidth=(width-(bestColumns-1)*GAP)/bestColumns,slotHeight=(height-(bestRows-1)*GAP)/bestRows;
        List<Page> pages=new ArrayList<>();
        for (int first=0;first<count;first+=bestColumns*bestRows) {
            List<Block> blocks=new ArrayList<>();
            double y=0;
            for (int row=first;row<Math.min(count,first+bestColumns*bestRows);row+=bestColumns) {
                double tallest=0;
                for (int i=row;i<Math.min(count,row+bestColumns);i++) {
                    ScreenSnapshot shot=shots.get(i);
                    double cell=fit(shot,slotWidth,slotHeight),line=cell*shot.aspect();
                    blocks.add(new Block(i,(i-row)*(slotWidth+GAP),y,cell,line));
                    tallest=Math.max(tallest,line*shot.rows());
                }
                // Rows close up to the panes they hold, so a sheet has no hole in the middle of it.
                y+=tallest+GAP;
            }
            Page page=new Page(List.copyOf(blocks));
            pages.add(center ? centered(page,shots,width,height) : page);
        }
        return pages;
    }

    /** One sheet with every pane where it is in the Fish window, as large as the sheet allows. */
    private static List<Page> arranged(List<ScreenSnapshot> shots,boolean center,double width,double height) {
        Rectangle2D all=null;
        for (ScreenSnapshot shot:shots) {
            if (shot.place()==null || shot.place().isEmpty()) return several(shots,center,width,height);
            all=all==null ? (Rectangle2D)shot.place().clone() : all.createUnion(shot.place());
        }
        double scale=Math.min(width/all.getWidth(),height/all.getHeight());
        for (ScreenSnapshot shot:shots) scale=Math.min(scale,MAX_CELL*shot.cols()/shot.place().getWidth());
        List<Block> blocks=new ArrayList<>();
        for (int i=0;i<shots.size();i++) {
            ScreenSnapshot shot=shots.get(i);
            Rectangle2D place=shot.place();
            blocks.add(new Block(i,(place.getX()-all.getX())*scale,(place.getY()-all.getY())*scale,
                    place.getWidth()/shot.cols()*scale,place.getHeight()/shot.rows()*scale));
        }
        Page page=new Page(List.copyOf(blocks));
        return List.of(center ? centered(page,shots,width,height) : page);
    }

    private static Page centered(Page page,List<ScreenSnapshot> shots,double width,double height) {
        Rectangle2D used=used(page,shots);
        double dx=(width-used.getWidth())/2-used.getX(),dy=(height-used.getHeight())/2-used.getY();
        List<Block> moved=new ArrayList<>();
        for (Block block:page.blocks()) moved.add(new Block(block.shot(),block.x()+dx,block.y()+dy,block.cellWidth(),block.cellHeight()));
        return new Page(List.copyOf(moved));
    }

    /** The part of the printable area a page's grids cover. */
    public static Rectangle2D used(Page page,List<ScreenSnapshot> shots) {
        Rectangle2D used=null;
        for (Block block:page.blocks()) {
            ScreenSnapshot shot=shots.get(block.shot());
            Rectangle2D grid=new Rectangle2D.Double(block.x(),block.y(),block.cellWidth()*shot.cols(),block.cellHeight()*shot.rows());
            used=used==null ? grid : used.createUnion(grid);
        }
        return used==null ? new Rectangle2D.Double() : used;
    }
}
