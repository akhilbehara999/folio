package dev.folio.reader;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import dev.folio.reader.FolioIcon.Kind;

public class NotesActivity extends StudioActivity {
    private LinearLayout list;
    private EditText search;
    private SharedPreferences pins;
    private NoteEditor editor;
    private String exporting;
    private record Item(File file,Note note,String preview){}
    private final List<Item> items=new ArrayList<>();
    private int generation;
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null)exporting=state.getString("exporting");
        pins=getSharedPreferences("pins.notes",MODE_PRIVATE);
        LinearLayout head=row();
        var back=symbol(Kind.BACK,ink,21);back.setContentDescription("Back");back.setOnClickListener(v->finish());
        head.addView(back,dp(48),dp(48));
        TextView title=label("Notes",30,ink,true);title.setPadding(dp(14),0,0,0);
        head.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        var lock=symbol(Kind.LOCK,accent,21);lock.setContentDescription("Open private copies");
        lock.setOnClickListener(v->startActivity(new Intent(this,VaultActivity.class).putExtra("surface",surface).putExtra("light",light)));
        head.addView(lock,dp(48),dp(48));add(head,-2);
        search=new EditText(this);
        search.setTypeface(getResources().getFont(R.font.manrope));
        search.setHint("Search your notes");search.setTextSize(15);
        search.setHintTextColor(muted);search.setTextColor(ink);
        search.setBackground(round(card,18));search.setSingleLine();
        search.setCompoundDrawablesWithIntrinsicBounds(new FolioIcon(Kind.SEARCH,muted,dp(19)),null,null,null);
        search.setCompoundDrawablePadding(dp(10));
        search.setPadding(dp(16),0,dp(16),0);add(search,52);
        LinearLayout actions=row();
        TextView newNote=label("＋  New note",15,0xffffffff,true);
        var fill=round(0xff355fc9,18);
        fill.setColors(new int[]{0xff2564d5,0xff594cc9});
        fill.setOrientation(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT);
        newNote.setBackground(fill);newNote.setGravity(Gravity.CENTER);
        newNote.setOnClickListener(v->edit(Note.file(this,UUID.randomUUID().toString()),new Note()));
        actions.addView(newNote,new LinearLayout.LayoutParams(0,-1,1));
        TextView secret=label("Private note",14,accent,true);
        secret.setContentDescription("New private note");secret.setGravity(Gravity.CENTER);
        secret.setBackground(frost(dp(18),light,accent));
        secret.setOnClickListener(v->vault(null,false));
        var right=new LinearLayout.LayoutParams(0,-1,1);right.leftMargin=dp(10);
        actions.addView(secret,right);add(actions,52);
        list=column();
        NoteEditor.watch(search,q->filter());
        add(list,-2);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putString("exporting",exporting);super.onSaveInstanceState(state);
    }
    @Override protected void onResume(){super.onResume();reload();}
    @Override protected void onPause(){if(editor!=null)editor.flush();super.onPause();}
    private void reload(){
        int ticket=++generation;
        list.removeAllViews();items.clear();
        new Thread(()->{
            List<Item> loaded=new ArrayList<>();
            File[] files=Note.dir(this).listFiles(f->f.isFile()&&!f.getName().endsWith(".tmp"));
            if(files!=null)for(File f:files)try{
                Note n=Note.read(f);
                loaded.add(new Item(f,n,n.markdown().substring(n.name().length()+4).trim()));
            }catch(Exception e){loaded.add(new Item(f,null,"Unable to read this note"));}
            runOnUiThread(()->{
                if(ticket!=generation||isDestroyed())return;
                items.addAll(loaded);filter();
            });
        }).start();
    }
    private boolean pinned(Item item){return pins.getBoolean(item.file.getName(),false);}
    private void filter(){
        list.removeAllViews();
        items.sort(Comparator.comparing(this::pinned).reversed().thenComparing(Comparator.comparingLong((Item i)->i.file.lastModified()).reversed()));
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        boolean first=true,wasPinned=false;
        for(Item item:items){
            Note n=item.note;
            String title=n==null?"Unavailable":n.name();
            if(!(title+" "+item.preview).toLowerCase(Locale.ROOT).contains(q))continue;
            boolean pin=pinned(item);
            if(first||pin!=wasPinned){
                TextView section=label(pin?"Pinned":q.isEmpty()?"Recent":"Results",18,ink,true);
                section.setPadding(dp(2),dp(first?8:22),0,dp(2));
                list.addView(section);first=false;wasPinned=pin;
            }
            int tasks=0,done=0;
            StringBuilder summary=new StringBuilder();
            if(n!=null)for(Note.Block block:n.blocks){
                if(block.style==Note.Style.Task){tasks++;if(block.checked)done++;}
                if(summary.length()<180&&!block.text.trim().isEmpty()){
                    if(summary.length()>0)summary.append("  ·  ");
                    summary.append(block.text.trim());
                }
            }
            int tint=pin?(light?0xff935000:0xffffc673):tasks>0?(light?0xff007865:0xff71dcc2):accent;
            LinearLayout cardView=column();cardView.setBackground(frost(dp(22),light,tint));
            cardView.setPadding(dp(17),dp(8),dp(8),dp(16));
            LinearLayout line=row();
            var icon=symbol(pin?Kind.STAR:tasks>0?Kind.QUEUE:Kind.TEXT,tint,17);
            line.addView(icon,dp(32),dp(32));
            TextView time=label(android.text.format.DateUtils.getRelativeTimeSpanString(item.file.lastModified()).toString(),12,muted,false);
            time.setPadding(dp(9),0,0,0);line.addView(time,new LinearLayout.LayoutParams(0,-2,1));
            if(tasks>0)line.addView(label(done+" / "+tasks+" done",12,tint,true));
            ImageView more=symbol(Kind.MORE,muted,19);more.setBackground(null);more.setContentDescription("Note options");
            more.setOnClickListener(v->options(v,item));line.addView(more,dp(48),dp(48));cardView.addView(line);
            TextView heading=label(title,19,ink,true);
            heading.setMaxLines(2);heading.setEllipsize(android.text.TextUtils.TruncateAt.END);cardView.addView(heading);
            TextView preview=label(n==null?item.preview:summary.toString(),14,muted,false);
            preview.setMaxLines(2);preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            preview.setPadding(0,dp(5),dp(10),0);preview.setLineSpacing(dp(4),1);
            if(preview.length()>0)cardView.addView(preview);
            if(tasks>0){
                ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                progress.setProgressTintList(android.content.res.ColorStateList.valueOf(tint));
                progress.setMax(tasks);progress.setProgress(done);
                var bar=new LinearLayout.LayoutParams(-1,dp(6));bar.setMargins(0,dp(13),dp(9),0);
                cardView.addView(progress,bar);
            }
            cardView.setOnClickListener(v->{if(n!=null)edit(item.file,n);else toast("Could not open note");});
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(10);list.addView(cardView,p);
        }
        if(list.getChildCount()==0){
            list.setGravity(Gravity.CENTER_HORIZONTAL);
            var badge=symbol(q.isEmpty()?Kind.PENCIL:Kind.SEARCH,accent,30);
            var p=new LinearLayout.LayoutParams(dp(68),dp(68));p.setMargins(0,dp(64),0,dp(18));list.addView(badge,p);
            TextView empty=label(q.isEmpty()?"Start your first note":"No matching notes",21,ink,true);
            empty.setGravity(Gravity.CENTER);list.addView(empty);
            TextView help=label(q.isEmpty()?"Capture an idea or make a checklist.\nYour notes save as you type.":"Try a different title or phrase.",15,muted,false);
            help.setGravity(Gravity.CENTER);help.setPadding(0,dp(8),0,0);list.addView(help);
        }
    }
    private void edit(File file,Note n){
        Dialog d=new Dialog(this,android.R.style.Theme_Material_NoActionBar);
        editor=new NoteEditor(this,d,n,false,doc->doc.write(file),()->{editor=null;search.setText("");reload();});
    }
    private void vault(File f,boolean move){
        Intent intent=new Intent(this,VaultActivity.class).putExtra("surface",surface).putExtra("light",light);
        if(f==null)intent.putExtra("newNote",true);
        else intent.putExtra("noteId",f.getName()).putExtra("moveNote",move);
        startActivity(intent);
    }
    private void options(View anchor,Item item){
        File file=item.file;
        PopupMenu p=new PopupMenu(this,anchor);
        if(item.note!=null){
            p.getMenu().add(pinned(item)?"Unpin":"Pin").setOnMenuItemClickListener(x->{
                pins.edit().putBoolean(file.getName(),!pinned(item)).apply();filter();return true;
            });
            p.getMenu().add("Copy to private").setOnMenuItemClickListener(x->{vault(file,false);return true;});
            p.getMenu().add("Move to private").setOnMenuItemClickListener(x->{vault(file,true);return true;});
            p.getMenu().add("Export Markdown").setOnMenuItemClickListener(x->{
                exporting=file.getName();
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/markdown").putExtra(Intent.EXTRA_TITLE,item.note.base()+".md"),701);return true;
            });
        }
        p.getMenu().add("Delete").setOnMenuItemClickListener(x->{
            new AlertDialog.Builder(this).setTitle("Delete this note?").setMessage("This permanently deletes the local note. Private copies are kept.")
                .setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,i)->{
                    if(file.delete())pins.edit().remove(file.getName()).apply();else toast("Could not delete note");
                    reload();
                }).show();return true;
        });
        p.show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=701||result!=RESULT_OK||data==null||data.getData()==null)return;
        new Thread(()->{
            try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")){
                out.write(Note.read(Note.file(this,exporting)).markdown().getBytes(StandardCharsets.UTF_8));
            }catch(Exception e){runOnUiThread(()->toast("Export failed"));return;}
            runOnUiThread(()->toast("Markdown saved"));
        }).start();
    }
}
