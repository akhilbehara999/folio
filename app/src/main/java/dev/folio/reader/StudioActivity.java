package dev.folio.reader;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import static dev.folio.reader.FolioIcon.Kind;

abstract class StudioActivity extends Activity {
    LinearLayout body;
    ScrollView scroll;
    int ink,muted,card,accent,surface;
    boolean light;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        light=getIntent().getBooleanExtra("light",false);
        ink=light?0xff14203c:0xfff4f6fc;
        muted=light?0xff53617a:0xffa6b1c6;
        card=light?Color.WHITE:0xff151922;
        accent=light?0xff2854ba:0xff99baff;
        surface=getIntent().getIntExtra("surface",Color.BLACK);
        if(light)getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        scroll=new ScrollView(this);
        scroll.setBackgroundColor(surface);
        scroll.setFitsSystemWindows(true);
        FrameLayout canvas=new FrameLayout(this);
        scroll.addView(canvas,new ScrollView.LayoutParams(-1,-2));
        body=column();
        body.setPadding(dp(20),dp(8),dp(20),dp(36));
        canvas.addView(body,new FrameLayout.LayoutParams(Math.min(getResources().getDisplayMetrics().widthPixels,dp(600)),-2,Gravity.CENTER_HORIZONTAL));
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int w=Math.min(r-l,dp(600));
            if(w>0 && body.getLayoutParams().width!=w){
                body.getLayoutParams().width=w;
                body.requestLayout();
            }
        });
        setContentView(scroll);
    }
    LinearLayout column(){
        LinearLayout col=new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }
    LinearLayout row(){
        LinearLayout r=new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }
    ImageView symbol(Kind kind,int tint,int pixels){
        ImageView v=new ImageView(this);
        v.setImageDrawable(new FolioIcon(kind,tint,dp(pixels)));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(round((tint&0xffffff)|0x1f000000,16));
        return v;
    }
    void top(String title,Kind icon,int tint,Runnable back){
        body.removeAllViews();
        scroll.scrollTo(0,0);
        LinearLayout bar=row();
        ImageView arrow=symbol(Kind.BACK,ink,21);
        arrow.setContentDescription("Back");
        arrow.setOnClickListener(v->back.run());
        bar.addView(arrow,dp(48),dp(48));
        TextView heading=label(title,22,ink,true);
        heading.setPadding(dp(14),0,dp(6),0);
        bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(symbol(icon,tint,24),dp(48),dp(48));
        add(bar,-2);
        body.setAlpha(.5f);
        body.setTranslationY(dp(6));
        body.animate().alpha(1).translationY(0).setDuration(170).start();
    }
    void note(String value){
        TextView n=text(value,14,muted,false);
        n.setBackground(round(card,18));
        n.setPadding(dp(16),dp(15),dp(16),dp(15));
    }
    void button(String value,Runnable click,boolean primary){
        TextView v=label(value,16,primary?Color.WHITE:ink,true);
        GradientDrawable bg=round(card,28);
        if(primary){
            bg.setColors(new int[]{0xff2466d5,0xff514acb});
            bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        }
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44649cff),bg,null));
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(10),dp(12),dp(10),dp(12));
        v.setMinHeight(dp(54));
        v.setOnClickListener(view->{view.performHapticFeedback(1);click.run();});
        add(v,-2);
    }
    TextView label(String value,int size,int color,boolean bold){
        TextView v=new TextView(this);
        v.setText(value);v.setTextSize(size);v.setTextColor(color);
        v.setTypeface(getResources().getFont(R.font.manrope));
        v.setFontVariationSettings(bold?"'wght' 690":"'wght' 480");
        v.setLetterSpacing(size>=18?-.032f:-.005f);
        v.setLineSpacing(dp(2),1);
        return v;
    }
    TextView text(String value,int size,int color,boolean bold){
        TextView v=label(value,size,color,bold);
        add(v,-2);
        return v;
    }
    void add(View v,int height){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,height<0?-2:dp(height));
        p.topMargin=dp(14);
        body.addView(v,p);
    }
    static Drawable frost(int radius,boolean light,int tint){
        int rgb=tint&0xffffff;
        GradientDrawable pane=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            light?new int[]{0xfaffffff,0xdffbfcff,0x34000000|rgb}:
                new int[]{0x42000000|rgb,0xeb171b29,0xed0e1019});
        pane.setCornerRadius(radius);
        pane.setStroke(2,light?0xe6ffffff:0x38ffffff);
        return new RippleDrawable(ColorStateList.valueOf(0x35a1c7ff),pane,null);
    }
    GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(radius));
        d.setStroke(1,light?0x15122441:0x18ffffff);
        return d;
    }
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    String size(long n){return android.text.format.Formatter.formatFileSize(this,n);}
    void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    void choices(String[] labels,int selected,java.util.function.IntConsumer change){
        LinearLayout row=new LinearLayout(this);
        add(row,50);
        for(int i=0;i<labels.length;i++){
            int index=i;
            TextView chip=label(labels[i],14,ink,true);
            chip.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);
            if(i>0)params.leftMargin=dp(6);
            row.addView(chip,params);
            chip.setBackground(round(i==selected?0xff3864da:card,18));
            chip.setTextColor(i==selected?Color.WHITE:ink);
            chip.setOnClickListener(v->{
                for(int j=0;j<row.getChildCount();j++){
                    TextView item=(TextView)row.getChildAt(j);
                    item.setBackground(round(index==j?0xff3864da:card,18));
                    item.setTextColor(index==j?Color.WHITE:ink);
                }
                change.accept(index);
            });
        }
    }

}
