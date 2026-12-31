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
        top("Notes",Kind.PENCIL,accent,this::finish);
        search=new EditText(this);
        search.setHint("Search titles and text");search.setTextSize(15);
        search.setHintTextColor(muted);search.setTextColor(ink);
        search.setBackground(round(card,24));search.setSingleLine();
        search.setPadding(dp(18),0,dp(18),0);add(search,50);
        list=column();
        NoteEditor.watch(search,q->filter());
        button("＋  New note",()->edit(Note.file(this,UUID.randomUUID().toString()),new Note()),true);
        button("New private note",()->vault(null,false),false);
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
        for(Item item:items){
            Note n=item.note;
            String title=n==null?"Unavailable":n.name();
            if(!(title+" "+item.preview).toLowerCase(Locale.ROOT).contains(q))continue;
            LinearLayout cardView=row();cardView.setBackground(round(card,18));
            cardView.setPadding(dp(16),dp(14),dp(6),dp(14));
            LinearLayout details=column();
            TextView heading=label((pinned(item)?"★  ":"")+title,17,ink,true);
            heading.setMaxLines(2);details.addView(heading);
            TextView preview=label(item.preview,14,muted,false);preview.setMaxLines(2);
            if(!item.preview.isEmpty())details.addView(preview);
            TextView time=label(android.text.format.DateUtils.getRelativeTimeSpanString(item.file.lastModified()).toString(),12,accent,false);
            time.setPadding(0,dp(8),0,0);details.addView(time);
            cardView.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            ImageView more=symbol(Kind.MORE,muted,18);more.setContentDescription("Note options");
            more.setOnClickListener(v->options(v,item));cardView.addView(more,dp(48),dp(48));
            cardView.setOnClickListener(v->{if(n!=null)edit(item.file,n);else toast("Could not open note");});
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(10);list.addView(cardView,p);
        }
        if(list.getChildCount()==0)list.addView(label(q.isEmpty()?"Your notes will appear here. Private notes live in Private copies.":"No matching notes",15,muted,false));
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
