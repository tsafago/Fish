package fish.print;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

/** The screens being printed and how, as pages for whatever sheet a printer turns out to hold. */
public final class ScreenDocument implements Spooler.Document {
    private final List<ScreenSnapshot> shots;
    private final PrintOptions options;
    private PrintLayout.Sheet laidOutFor;
    private List<PrintLayout.Page> pages=List.of();

    public ScreenDocument(List<ScreenSnapshot> shots,PrintOptions options) {
        this.shots=List.copyOf(shots); this.options=options;
    }

    public List<ScreenSnapshot> shots() { return shots; }
    public PrintOptions options() { return options; }

    public synchronized List<PrintLayout.Page> layout(PrintLayout.Sheet sheet) {
        if (!sheet.equals(laidOutFor)) {
            pages=PrintLayout.pages(shots,options,sheet.width(),sheet.height());
            laidOutFor=sheet;
        }
        return pages;
    }

    @Override public int pages(PrintLayout.Sheet sheet) { return layout(sheet).size(); }

    @Override public void draw(Graphics2D g,int page,PrintLayout.Sheet sheet) {
        PagePainter.paint(g,layout(sheet).get(page),shots,options.monochrome());
    }

    /** One page as a picture of the whole sheet, {@code scale} pixels to the point: for the preview and for samples. */
    public BufferedImage image(PrintLayout.Sheet sheet,int page,double scale) {
        BufferedImage image=new BufferedImage(Math.max(1,(int)Math.round(sheet.paperWidth()*scale)),
                Math.max(1,(int)Math.round(sheet.paperHeight()*scale)),BufferedImage.TYPE_INT_RGB);
        Graphics2D g=image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0,0,image.getWidth(),image.getHeight());
            g.scale(scale,scale);
            g.translate(sheet.x(),sheet.y());
            if (page<pages(sheet)) draw(g,page,sheet);
        } finally { g.dispose(); }
        return image;
    }
}
