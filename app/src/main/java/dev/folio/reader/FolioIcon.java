package dev.folio.reader;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** The reader's line icons use a shared 24-unit grid. */
final class FolioIcon extends Drawable {
    enum Kind { SETTINGS, MUSIC, VIDEO, QUEUE, SKIP, REWIND, REPEAT, SHUFFLE, VOLUME, PDF, WORD, SLIDES, SHEET, BOOK, IMAGE, TEXT, FOLDER, BACK, PREVIOUS, NEXT,
        SHIELD, STAR, SORT, TRASH, PENCIL, EXPORT, INFO, EYE, LOCK, RESIZE, COMPRESS, CONVERT, TOOLS, SCAN, SEARCH, THEME, MORE, FIT, ROTATE, PLAY, PAUSE, PLUS, MINUS }

    private final Kind kind;
    private final int size;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

    FolioIcon(Kind kind, int color, int size) {
        this.kind = kind;
        this.size = size;
        ink.setColor(color);
        ink.setStrokeWidth(1.65f);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public void draw(Canvas canvas) {
        int saved = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        ink.setStyle(Paint.Style.STROKE);
        switch (kind) {
            case PDF, WORD -> {
                line(canvas, 5, 3, 14, 3, 19, 8, 19, 21, 5, 21, 5, 3);
                line(canvas, 14, 3, 14, 8, 19, 8);
                if (kind == Kind.WORD) {
                    line(canvas, 8, 12, 16, 12);
                    line(canvas, 8, 16, 16, 16);
                }
            }
            case SLIDES -> {
                canvas.drawRoundRect(3, 4, 21, 16, 1.6f, 1.6f, ink);
                line(canvas, 12, 16, 12, 20);
                line(canvas, 8, 21, 12, 18, 16, 21);
            }
            case SHEET -> {
                canvas.drawRoundRect(3, 4, 21, 20, 2, 2, ink);
                line(canvas, 10, 4, 10, 20);
                line(canvas, 3, 9, 21, 9);
                line(canvas, 3, 14, 21, 14);
            }
            case BOOK -> {
                line(canvas, 12, 6, 8, 4, 3, 4, 3, 18, 8, 18, 12, 20, 16, 18, 21, 18, 21, 4, 16, 4, 12, 6, 12, 20);
            }
            case IMAGE -> {
                canvas.drawRoundRect(3, 4, 21, 20, 2, 2, ink);
                canvas.drawCircle(8, 9, 1.2f, ink);
                line(canvas, 4, 17, 9, 13, 12, 15, 16, 11, 21, 17);
            }
            case TEXT -> {
                line(canvas, 4, 6, 20, 6);
                line(canvas, 4, 12, 16, 12);
                line(canvas, 4, 18, 12, 18);
            }
            case FOLDER -> line(canvas, 3, 6, 9, 6, 11, 8, 21, 8, 21, 19, 3, 19, 3, 6);
            case BACK -> {
                line(canvas, 19, 12, 5, 12);
                line(canvas, 11, 6, 5, 12, 11, 18);
            }
            case PREVIOUS -> line(canvas, 14, 6, 8, 12, 14, 18);
            case NEXT -> line(canvas, 10, 6, 16, 12, 10, 18);
            case TOOLS -> {for(int x=4;x<=14;x+=10)for(int y=4;y<=14;y+=10)canvas.drawRoundRect(x,y,x+6,y+6,1,1,ink);}
            case SEARCH -> {canvas.drawCircle(10,10,6.5f,ink);line(canvas,15,15,21,21);}
            case SETTINGS -> {
                Path gear=new Path();
                for(int k=0;k<32;k++){
                    double a=(k+.5)*Math.PI/16;
                    float r=k%4<2?10:8;
                    float x=12+r*(float)Math.cos(a),y=12+r*(float)Math.sin(a);
                    if(k==0)gear.moveTo(x,y);else gear.lineTo(x,y);
                }
                gear.close();canvas.drawPath(gear,ink);canvas.drawCircle(12,12,3.2f,ink);
            }
            case THEME -> {canvas.drawCircle(12,12,8.5f,ink);ink.setStyle(Paint.Style.FILL);canvas.drawArc(3.5f,3.5f,20.5f,20.5f,90,180,true,ink);}
            case SCAN -> {
                line(canvas,4,8,4,4,8,4);line(canvas,16,4,20,4,20,8);
                line(canvas,4,16,4,20,8,20);line(canvas,16,20,20,20,20,16);line(canvas,3,12,21,12);
            }
            case MORE -> {
                ink.setStyle(Paint.Style.FILL);
                for (int y = 6; y <= 18; y += 6) canvas.drawCircle(12, y, 1.3f, ink);
            }
            case SHIELD -> {
                Path shield=new Path();
                shield.moveTo(12,2);shield.lineTo(20,5);shield.lineTo(20,11);
                shield.quadTo(20,18,12,22);shield.quadTo(4,18,4,11);shield.lineTo(4,5);shield.close();
                canvas.drawPath(shield,ink);line(canvas,8,11,11,14,16,9);
            }
            case TRASH -> {
                line(canvas,3,6,21,6);line(canvas,9,6,9,3,15,3,15,6);
                line(canvas,5,6,6,21,18,21,19,6);line(canvas,10,10,10,17);line(canvas,14,10,14,17);
            }
            case PENCIL -> {line(canvas,4,16,17,3,21,7,8,20,3,21,4,16);line(canvas,14,6,18,10);}
            case SORT -> {line(canvas,3,6,21,6);line(canvas,3,12,16,12);line(canvas,3,18,11,18);}
            case STAR -> line(canvas,12,2,15,9,22,9,16.5f,14,18.5f,21,12,17,5.5f,21,7.5f,14,2,9,9,9,12,2);
            case EXPORT -> {line(canvas,12,3,12,15);line(canvas,7,10,12,15,17,10);line(canvas,4,15,4,20,20,20,20,15);}
            case INFO -> {canvas.drawCircle(12,12,9,ink);line(canvas,12,11,12,16);canvas.drawCircle(12,7.5f,.45f,ink);}
            case EYE -> {
                Path lens=new Path();lens.moveTo(2,12);lens.quadTo(12,-2,22,12);lens.quadTo(12,26,2,12);
                canvas.drawPath(lens,ink);canvas.drawCircle(12,12,3,ink);
            }
            case LOCK -> {
                canvas.drawRoundRect(4,10,20,21,3,3,ink);
                canvas.drawArc(7,2,17,12,180,180,false,ink);
                line(canvas,7,7,7,10); line(canvas,17,7,17,10); line(canvas,12,14,12,17);
            }
            case RESIZE -> {
                line(canvas, 4, 14, 4, 20, 10, 20);
                line(canvas, 14, 4, 20, 4, 20, 10);
                line(canvas, 4, 20, 20, 4);
            }
            case COMPRESS -> {
                line(canvas, 4, 4, 10, 10);
                line(canvas, 4, 10, 10, 10, 10, 4);
                line(canvas, 20, 20, 14, 14);
                line(canvas, 14, 20, 14, 14, 20, 14);
            }
            case CONVERT -> {
                line(canvas, 3, 8, 20, 8, 15, 3);
                line(canvas, 21, 16, 4, 16, 9, 21);
            }
            case FIT -> {
                line(canvas, 4, 9, 4, 4, 9, 4);
                line(canvas, 15, 4, 20, 4, 20, 9);
                line(canvas, 20, 15, 20, 20, 15, 20);
                line(canvas, 9, 20, 4, 20, 4, 15);
            }
            case ROTATE -> {
                canvas.drawRoundRect(7, 5, 17, 19, 1.5f, 1.5f, ink);
                canvas.drawArc(2, 2, 22, 22, 195, 64, false, ink);
                line(canvas, 7, 1, 11, 2, 9, 6);
                canvas.drawArc(2, 2, 22, 22, 15, 64, false, ink);
                line(canvas, 17, 23, 13, 22, 15, 18);
            }
            case MUSIC -> {
                line(canvas,9,17,9,6,20,3,20,14);
                line(canvas,9,10,20,7);
                ink.setStyle(Paint.Style.FILL);
                canvas.drawOval(2,15,10,21,ink);canvas.drawOval(13,12,21,18,ink);
            }
            case VIDEO -> {
                canvas.drawRoundRect(2,5,22,19,4,4,ink);
                line(canvas,10,9,15,12,10,15,10,9);
            }
            case QUEUE -> {
                line(canvas,3,5,21,5);line(canvas,3,11,14,11);line(canvas,3,17,11,17);
                line(canvas,17,14,21,17,17,20,17,14);
            }
            case SKIP, REWIND -> {
                if(kind==Kind.REWIND)canvas.scale(-1,1,12,12);
                ink.setStyle(Paint.Style.FILL);
                line(canvas,4,5,15,12,4,19,4,5);
                canvas.drawRoundRect(16,5,19,19,1,1,ink);
            }
            case REPEAT -> {
                line(canvas,3,11,3,6,20,6,17,3);line(canvas,20,6,17,9);
                line(canvas,21,13,21,18,4,18,7,21);line(canvas,4,18,7,15);
            }
            case SHUFFLE -> {
                line(canvas,3,6,7,6,16,18,21,18,18,15);line(canvas,21,18,18,21);
                line(canvas,3,18,7,18,10,14);line(canvas,14,10,16,6,21,6,18,3);line(canvas,21,6,18,9);
            }
            case VOLUME -> {
                line(canvas,3,9,7,9,12,5,12,19,7,15,3,15,3,9);
                canvas.drawArc(6,6,18,18,-40,80,false,ink);canvas.drawArc(2,2,22,22,-40,80,false,ink);
            }
            case PLAY -> {
                ink.setStyle(Paint.Style.FILL);
                line(canvas, 8, 5, 19, 12, 8, 19, 8, 5);
            }
            case PAUSE -> {
                ink.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(7, 5, 10, 19, 1, 1, ink);
                canvas.drawRoundRect(14, 5, 17, 19, 1, 1, ink);
            }
            case MINUS -> line(canvas, 5, 12, 19, 12);
            case PLUS -> {
                line(canvas, 5, 12, 19, 12);
                line(canvas, 12, 5, 12, 19);
            }
        }
        canvas.restoreToCount(saved);
    }

    private void line(Canvas canvas, float... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, ink);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }

    @Override public void setAlpha(int alpha) { ink.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { ink.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
