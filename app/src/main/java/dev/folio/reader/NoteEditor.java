package dev.folio.reader;

import android.app.Dialog;
import android.graphics.Typeface;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.Collections;
import java.util.function.Consumer;
import dev.folio.reader.Note.*;

final class NoteEditor {
    interface Save { void write(Note note)throws Exception; }
    private final StudioActivity a;
    private final Note doc;
    private final Dialog dialog;
    private final Save save;
    private final LinearLayout rows;
    private final TextView status;
    private final Runnable autosave=this::flush;
    private Block active;
    private boolean dirty;
    private final boolean secure;
    static void watch(EditText input,Consumer<String> update){
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){update.accept(s.toString());}
            public void afterTextChanged(Editable s){}
        });
    }
    NoteEditor(StudioActivity host,Dialog d,Note note,boolean secure,Save save,Runnable closed){
        a=host;dialog=d;doc=note;this.save=save;this.secure=secure;
        LinearLayout root=a.column();
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(a.surface);
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        root.setPadding(a.dp(16),0,a.dp(12),0);
        LinearLayout bar=a.row();
        var badge=a.symbol(secure?FolioIcon.Kind.LOCK:FolioIcon.Kind.PENCIL,a.accent,17);
        bar.addView(badge,a.dp(34),a.dp(34));
        bar.setPadding(0,a.dp(10),0,a.dp(10));
        status=a.label(secure?"Private note":"Note",14,a.muted,true);
        status.setPadding(a.dp(10),0,0,0);
        bar.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        TextView done=action("Done",()->{if(flush())dialog.dismiss();});
        done.setTextColor(0xffffffff);done.setBackground(a.round(0xff365ecd,24));done.setMinWidth(a.dp(78));
        bar.addView(done);
        root.addView(bar);
        ScrollView scroller=new ScrollView(a);
        LinearLayout page=a.column();
        EditText title=input(doc.title,"Untitled",31,true);
        title.setSingleLine();
        watch(title,s->{doc.title=s;changed();});
        title.setLetterSpacing(-.035f);page.addView(title);
        View divider=new View(a);divider.setBackgroundColor(a.light?0x18000000:0x25ffffff);
        page.addView(divider,-1,a.dp(1));
        rows=a.column();
        rows.setPadding(0,a.dp(12),0,a.dp(60));
        page.addView(rows);
        scroller.addView(page);
        root.addView(scroller,new LinearLayout.LayoutParams(-1,0,1));
        HorizontalScrollView tools=new HorizontalScrollView(a);
        tools.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=a.row();strip.setBackground(a.round(a.card,22));
        strip.setPadding(a.dp(4),a.dp(5),a.dp(4),a.dp(5));
        for(Style style:new Style[]{Style.Text,Style.Task,Style.Heading,Style.Bullet,Style.Number,Style.Subheading,Style.Quote,Style.Code,Style.Divider}){
            TextView tool=action("+ "+style,()->insert(style));
            tool.setBackground(a.round(a.light?0xffedf2ff:0xff222c40,16));
            var p=new LinearLayout.LayoutParams(-2,-2);p.setMargins(a.dp(3),0,a.dp(3),0);strip.addView(tool,p);
        }
        tools.setPadding(0,a.dp(6),0,a.dp(10));
        tools.addView(strip);root.addView(tools);
        render(null);
        dialog.setContentView(root);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.setOnCancelListener(x->flush());
        dialog.setOnDismissListener(x->{status.removeCallbacks(autosave);closed.run();});
        dialog.setOnKeyListener((x,k,e)->k==KeyEvent.KEYCODE_BACK&&e.getAction()==KeyEvent.ACTION_UP&&!flush());
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        dialog.getWindow().setLayout(-1,-1);
    }
    private TextView action(String text,Runnable run){
        TextView v=a.label(text,14,a.accent,true);
        v.setPadding(a.dp(12),0,a.dp(12),0);
        v.setGravity(Gravity.CENTER);v.setMinHeight(a.dp(48));v.setMinWidth(a.dp(48));
        v.setOnClickListener(x->run.run());return v;
    }
    private EditText input(String value,String hint,int size,boolean bold){
        EditText v=new EditText(a);
        v.setSaveEnabled(false);
        if(secure){
            v.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            v.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        v.setTypeface(a.getResources().getFont(R.font.manrope));
        v.setFontVariationSettings(bold?"'wght' 700":"'wght' 470");
        v.setTextSize(size);v.setTextColor(a.ink);v.setHintTextColor(a.muted);
        v.setBackground(null);v.setPadding(a.dp(6),a.dp(9),a.dp(6),a.dp(9));
        v.setLineSpacing(a.dp(4),1);
        v.setHint(hint);v.setText(value);return v;
    }
    private void changed(){
        dirty=true;status.setText(R.string.note_saving);status.removeCallbacks(autosave);status.postDelayed(autosave,550);
    }
    boolean flush(){
        status.removeCallbacks(autosave);
        if(dirty)try{
            save.write(doc);dirty=false;status.setText(secure?R.string.note_private:R.string.note_local);
        }catch(Exception e){status.setText(R.string.note_failed);}
        return !dirty;
    }
    private void insert(Style style){
        if(doc.blocks.size()>=1000){a.toast("Limit of 1,000 blocks reached");return;}
        Block b=new Block(style,"",false);
        int i=doc.blocks.indexOf(active);
        doc.blocks.add(i<0?doc.blocks.size():i+1,b);
        changed();render(b);
    }
    private void render(Block focus){
        active=focus;
        rows.removeAllViews();
        int number=0;
        for(Block b:doc.blocks){
            LinearLayout row=a.row();
            number=b.style==Style.Number?number+1:0;
            if(b.style==Style.Task){
                CheckBox check=new CheckBox(a);
                check.setContentDescription("Completed");check.setChecked(b.checked);
                check.setOnCheckedChangeListener((v,on)->{b.checked=on;changed();});
                row.addView(check);
            }else if(b.style==Style.Bullet||b.style==Style.Number||b.style==Style.Quote)
                row.addView(a.label(b.style==Style.Bullet?" • ":b.style==Style.Quote?" ▏":number+". ",17,a.accent,true));
            if(b.style==Style.Divider){
                View line=new View(a);line.setBackgroundColor(a.muted);
                row.addView(line,new LinearLayout.LayoutParams(0,a.dp(1),1));
            }else{
                int size=b.style==Style.Heading?23:b.style==Style.Subheading?19:16;
                EditText v=input(b.text,b.style==Style.Text?"Start writing…":b.style.toString(),size,size>16);
                if(b.style==Style.Code){v.setTypeface(Typeface.MONOSPACE);v.setBackground(a.round(a.card,10));}
                v.setOnFocusChangeListener((x,on)->{if(on)active=b;});
                watch(v,s->{b.text=s;changed();});
                row.addView(v,new LinearLayout.LayoutParams(0,-2,1));
                if(focus==b)v.post(()->{v.requestFocus();v.setSelection(v.length());});
            }
            ImageView more=a.symbol(FolioIcon.Kind.MORE,a.muted,17);more.setBackground(null);
            more.setContentDescription("Block options");
            more.setOnClickListener(v->options(v,b));
            row.addView(more,a.dp(48),a.dp(48));rows.addView(row);
        }
    }
    private void options(View anchor,Block b){
        int i=doc.blocks.indexOf(b);
        PopupMenu menu=new PopupMenu(a,anchor);
        if(b.style!=Style.Divider){
            SubMenu types=menu.getMenu().addSubMenu("Turn into");
            for(Style s:Style.values())if(s!=Style.Divider&&s!=b.style)
                types.add(s.name()).setOnMenuItemClickListener(x->{b.style=s;changed();render(b);return true;});
        }
        if(i>0)menu.getMenu().add("Move up").setOnMenuItemClickListener(x->{Collections.swap(doc.blocks,i,i-1);changed();render(b);return true;});
        if(i+1<doc.blocks.size())menu.getMenu().add("Move down").setOnMenuItemClickListener(x->{Collections.swap(doc.blocks,i,i+1);changed();render(b);return true;});
        menu.getMenu().add("Delete block").setOnMenuItemClickListener(x->{
            doc.blocks.remove(b);changed();render(null);
            TextView undo=action("Undo deletion",()->{if(doc.blocks.size()<1000){doc.blocks.add(i,b);changed();render(b);}});
            rows.addView(undo,i);return true;
        });
        menu.show();
    }
}
