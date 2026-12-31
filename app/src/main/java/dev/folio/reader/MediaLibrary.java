package dev.folio.reader;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import dev.folio.reader.FolioIcon.Kind;

public final class MediaLibrary extends StudioActivity {
    record Item(Uri uri,String name,long size){}
    private boolean video;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    static String type(String name,String mime){
        String m=mime==null?"":mime.toLowerCase(Locale.ROOT);
        if(m.startsWith("video/"))return "Videos";
        if(m.startsWith("audio/"))return "Music";
        return switch(name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT)){
            case "mp4","m4v","mkv","webm","3gp","mov","ts","avi" -> "Videos";
            case "mp3","m4a","aac","ogg","opus","wav","flac","amr","oga","mid" -> "Music";
            default -> null;
        };
    }
    static Item describe(Context c,Uri uri){
        String name=uri.getLastPathSegment();
        long size=-1;
        try(var cursor=c.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                int n=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=cursor.getColumnIndex(OpenableColumns.SIZE);
                if(n>=0&&!cursor.isNull(n))name=cursor.getString(n);
                if(s>=0&&!cursor.isNull(s))size=cursor.getLong(s);
            }
        }catch(RuntimeException ignored){}
        return new Item(uri,name==null?"Media":name,size);
    }
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("media",MODE_PRIVATE);}
    private static List<Item> history(Context c,boolean video){
        var list=new ArrayList<Item>();
        try{
            JSONArray a=new JSONArray(prefs(c).getString(video?"video":"music","[]"));
            for(int i=0;i<a.length();i++){
                var r=a.getJSONArray(i);
                list.add(new Item(Uri.parse(r.getString(0)),r.getString(1),r.getLong(2)));
            }
        }catch(JSONException ignored){}
        return list;
    }
    static void remember(Context c,boolean video,Uri old,Item item){
        var list=history(c,video);
        list.removeIf(i->i.uri.equals(old)||item!=null&&i.uri.equals(item.uri));
        if(item!=null)list.add(0,item);
        JSONArray a=new JSONArray();
        for(Item i:list.subList(0,Math.min(list.size(),40)))a.put(new JSONArray().put(i.uri.toString()).put(i.name).put(i.size));
        prefs(c).edit().putString(video?"video":"music",a.toString()).apply();
    }
    static void persist(Context c,Uri uri){
        for(int flags:new int[]{3,1})try{
            c.getContentResolver().takePersistableUriPermission(uri,flags);break;
        }catch(RuntimeException ignored){}
    }
    static void play(Activity a,List<Uri> inputs,boolean video){
        if(inputs.isEmpty())return;
        ArrayList<Uri> files=new ArrayList<>();
        for(Uri u:inputs)if("content".equals(u.getScheme())&&!files.contains(u)){
            files.add(u);
            if(files.size()==100)break;
        }
        if(files.isEmpty())return;
        if(inputs.size()>100)Toast.makeText(a,"Playing the first 100 files",Toast.LENGTH_LONG).show();
        a.startActivity(new Intent(a,PlayerActivity.class).putExtra("video",video)
            .putParcelableArrayListExtra("files",files).putExtra("queueId",UUID.randomUUID().toString()));
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);video="Videos".equals(getIntent().getStringExtra("tool"));
    }
    @Override protected void onResume(){super.onResume();render();}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
    private void render(){
        Kind icon=video?Kind.VIDEO:Kind.MUSIC;
        top(video?"Videos":"Music",icon,accent,this::finish);
        button(video?"Choose videos":"Choose music",()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType(video?"video/*":"audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),71),true);
        if(!video&&PlaybackService.active)button("Now playing",()->startActivity(new Intent(this,PlayerActivity.class)),false);
        var list=history(this,video);
        if(list.isEmpty()){note("Choose one file or select several to play in order. Recently played files will appear here.");return;}
        text("Recently played",18,ink,true);
        for(Item i:list){
            var line=row();line.setBackground(round(card,18));line.setPadding(dp(12),dp(10),dp(4),dp(10));
            line.addView(symbol(icon,accent,21),dp(44),dp(44));
            var detail=column();detail.setPadding(dp(12),0,0,0);
            TextView title=label(i.name,15,ink,true);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            detail.addView(title);
            int position=prefs(this).getInt("pos"+i.uri,0);
            detail.addView(label((i.size>=0?size(i.size):"Media")+(video&&position>0?"  ·  Resume "+PlayerActivity.time(position):""),13,muted,false));
            line.addView(detail,new LinearLayout.LayoutParams(0,-2,1));
            line.setOnClickListener(v->play(this,Collections.singletonList(i.uri),video));
            var more=symbol(Kind.MORE,muted,18);more.setContentDescription("Options for "+i.name);
            more.setOnClickListener(v->menu(v,i));line.addView(more,dp(48),dp(48));add(line,-2);
        }
    }
    private void menu(View v,Item item){
        var p=new PopupMenu(this,v);
        p.getMenu().add("Play").setOnMenuItemClickListener(x->{play(this,Collections.singletonList(item.uri),video);return true;});
        p.getMenu().add("Rename").setOnMenuItemClickListener(x->{rename(item);return true;});
        p.getMenu().add("Share").setOnMenuItemClickListener(x->{
            try{startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(video?"video/*":"audio/*")
                .putExtra(Intent.EXTRA_STREAM,item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share file"));}
            catch(RuntimeException e){toast("This provider cannot share the file");}return true;
        });
        p.getMenu().add("File details").setOnMenuItemClickListener(x->{
            new AlertDialog.Builder(this).setTitle(item.name).setMessage((item.size>=0?size(item.size):"Unknown size")+"\n"+item.uri.getAuthority())
                .setPositiveButton("Close",null).show();return true;
        });
        p.getMenu().add("Remove from history").setOnMenuItemClickListener(x->{remember(this,video,item.uri,null);render();return true;});
        p.show();
    }
    static String renamed(String base,String old){
        String clean=base.trim();
        int dot=old.lastIndexOf('.');
        String ext=dot>0?old.substring(dot):"";
        if(clean.isEmpty()||clean.equals(".")||clean.equals("..")||clean.matches("(?s).*[\\p{Cntrl}/\\\\].*"))return null;
        return clean.toLowerCase(Locale.ROOT).endsWith(ext.toLowerCase(Locale.ROOT))?clean:clean+ext;
    }
    private void rename(Item item){
        if(item.uri.equals(PlaybackService.current)){toast("Stop playback before renaming this file");return;}
        EditText input=new EditText(this);input.setSingleLine();
        int end=item.name.lastIndexOf('.');
        input.setText(end>0?item.name.substring(0,end):item.name);input.selectAll();
        var dialog=new AlertDialog.Builder(this).setTitle("Rename file").setView(input)
            .setNegativeButton("Cancel",null).setPositiveButton("Rename",null).show();
        dialog.getButton(-1).setOnClickListener(v->{
            String name=renamed(input.getText().toString(),item.name);
            if(name==null){input.setError("Enter a valid name");return;}
            dialog.dismiss();
            worker.execute(()->{
                try{
                    Uri u=DocumentsContract.renameDocument(getContentResolver(),item.uri,name);
                    if(u==null)throw new IllegalStateException();
                    persist(this,u);
                    Item updated=describe(this,u);
                    runOnUiThread(()->{
                        var pref=prefs(this);
                        int pos=pref.getInt("pos"+item.uri,0);
                        pref.edit().remove("pos"+item.uri).putInt("pos"+u,pos).apply();
                        remember(this,video,item.uri,updated);
                        if(!isDestroyed())render();
                    });
                }catch(Exception e){runOnUiThread(()->toast("Rename unavailable. Reopen a writable file using the system picker."));}
            });
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==71&&result==RESULT_OK&&data!=null)play(this,BatchActivity.uris(data),video);
    }
}
