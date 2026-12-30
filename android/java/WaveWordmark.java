package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

import static app.local.yandexmusicbld.Art.*;

/** One measured, accessible title. The optional YS font and the bundled
 * Manrope have different advances, including for the Cyrillic letters. */
final class WaveWordmark extends View {
    private static final String FIRST="Яндекс",LAST="Музыка",SUFFIX="BLD";
    private final Paint face=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint edition=new Paint(face),image=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF alphaBounds=new RectF();
    private final Rect caps=new Rect();
    private final Drawable spark;
    private static Bitmap alpha;
    private float start,end,tail,baseline,editionY;

    WaveWordmark(Main context){
        super(context);
        face.setTypeface(type(800));face.setColor(WHITE);face.setLetterSpacing(-.038f);
        edition.setTypeface(type(800));edition.setTextSkewX(-.155f);edition.setLetterSpacing(-.035f);
        Drawable original=RsResources.symbol("burst");
        spark=original!=null?original:context.getDrawable(R.drawable.i_burst).mutate();
        spark.setTint(0xffffeb00);
        // Keep the app's original alpha silhouette. Subdue the metallic
        // highlights which otherwise break up its strokes at 14–22 dp.
        image.setColorFilter(new PorterDuffColorFilter(0xbaff536a,PorterDuff.Mode.SRC_ATOP));
        if(alpha==null){
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inScaled=false;opts.inSampleSize=4;
            alpha=BitmapFactory.decodeResource(getResources(),R.drawable.alpha,opts);
            if(alpha!=null)alpha.setHasMipMap(true);
        }
        setContentDescription("Яндекс Музыка, альфа BLD");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(false);
    }

    private float measure(float em){
        face.setTextSize(em);edition.setTextSize(.91f*em);
        // Include the overhang of the slanted D in the visual centre.
        return face.measureText(FIRST)+face.measureText(LAST)+edition.measureText(SUFFIX)
            +em*(.13f+1.01f+.12f+.29f+.94f+.09f+.10f);
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        if(w<=0||h<=0)return;
        float em=Math.min(dp(26),h*.58f),room=w-dp(2);
        float width=measure(em);
        if(width>room){
            em*=Math.max(1,room)/width;
            width=measure(em);
        }
        face.getTextBounds(FIRST,0,1,caps);
        float cy=h*.5f;
        baseline=cy-caps.exactCenterY();
        edition.getTextBounds(SUFFIX,0,SUFFIX.length(),caps);
        editionY=cy-caps.exactCenterY();
        edition.setShader(new LinearGradient(0,cy-em*.42f,0,cy+em*.42f,
            0xffff8c91,0xffff405b,Shader.TileMode.CLAMP));
        start=(w-width)*.5f;
        float burst=start+face.measureText(FIRST)+em*.13f;
        spark.setBounds(Math.round(burst),Math.round(cy-em*.505f),
            Math.round(burst+em*1.01f),Math.round(cy+em*.505f));
        end=burst+em*1.13f;
        float x=end+face.measureText(LAST)+em*.29f;
        alphaBounds.set(x,cy-em*.47f,x+em*.94f,cy+em*.47f);
        tail=alphaBounds.right+em*.09f;
    }

    @Override protected void onDraw(Canvas canvas){
        canvas.drawText(FIRST,start,baseline,face);
        spark.draw(canvas);
        canvas.drawText(LAST,end,baseline,face);
        if(alpha!=null)canvas.drawBitmap(alpha,null,alphaBounds,image);
        canvas.drawText(SUFFIX,tail,editionY,edition);
    }
}
