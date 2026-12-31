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
        if(MediaStore.AUTHORITY.equals(uri.getAuthority()))return;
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
        Intent intent=new Intent(a,PlayerActivity.class).putExtra("video",video)
            .putParcelableArrayListExtra("files",files).putExtra("queueId",UUID.randomUUID().toString());
        if(a instanceof MediaLibrary screen){
            Map<Uri,String> names=new HashMap<>();
            for(Item i:screen.shown)names.put(i.uri,i.name);
            ArrayList<String> labels=new ArrayList<>();
            for(Uri u:files){
                String label=names.get(u);
                labels.add(label==null?null:label.substring(0,Math.min(160,label.length())));
            }
            intent.putStringArrayListExtra("labels",labels);
        }
        a.startActivity(intent);
    }
    private static final int ACCESS=72,WRITE=73;
    private final List<Item> library=new ArrayList<>(),shown=new ArrayList<>();
    private final Map<Uri,String> subtitles=new HashMap<>();
    private final ExecutorService artwork=Executors.newFixedThreadPool(2);
    private final android.util.LruCache<Uri,android.graphics.Bitmap> cache=new android.util.LruCache<>(8*1024*1024){
        @Override protected int sizeOf(Uri u,android.graphics.Bitmap b){return b.getByteCount();}
    };
    private final Cards adapter=new Cards();
    private GridView grid;
    private TextView status,heading,allFiles;
    private record Folder(String id,String name,String parent,List<Item> files){}
    private final Set<String> duplicateNames=new HashSet<>();
    private String libraryName(){return video?"Videos":"Music";}
    private String allLabel(){return video?"All videos":"All music";}
    private final Map<String,Folder> folders=new LinkedHashMap<>();
    private final List<Folder> visibleFolders=new ArrayList<>();
    private static final String ALL="*";
    private String selectedFolder,folderSearch="";
    private int folderPosition;
    private boolean browsingFolders(){return !recent&&selectedFolder==null;}
    private void openFolder(String id){
        if(browsingFolders()){
            folderSearch=search.getText().toString();
            folderPosition=grid.getFirstVisiblePosition();
        }
        selectedFolder=id;
        search.setText(id==null?folderSearch:"");
        grid.setSelection(id==null?folderPosition:0);
    }
    @Override public void onBackPressed(){
        if(recent){recent=false;search.setText("");reload();return;}
        if(selectedFolder!=null){openFolder(null);return;}
        super.onBackPressed();
    }
    private EditText search;
    private LinearLayout actions;
    private boolean recent,byName,requesting,scanning;
    private int generation;
    private Item pending;
    private String pendingName;
    private android.os.CancellationSignal scan;
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refresh=this::reload;
    private final android.database.ContentObserver observer=new android.database.ContentObserver(handler){
        @Override public void onChange(boolean self){
            handler.removeCallbacks(refresh);handler.postDelayed(refresh,400);
        }
    };
    static String permission(boolean video){
        return android.os.Build.VERSION.SDK_INT<33?android.Manifest.permission.READ_EXTERNAL_STORAGE:
            video?android.Manifest.permission.READ_MEDIA_VIDEO:android.Manifest.permission.READ_MEDIA_AUDIO;
    }
    private boolean granted(String name){return checkSelfPermission(name)==android.content.pm.PackageManager.PERMISSION_GRANTED;}
    private boolean limited(){
        return video&&android.os.Build.VERSION.SDK_INT>=34&&!granted(permission(true))
            &&granted(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }
    private boolean allowed(){return granted(permission(video))||limited();}
    private void ask(){
        if(requesting)return;
        requesting=true;
        prefs(this).edit().putBoolean("asked"+permission(video),true).apply();
        requestPermissions(video&&android.os.Build.VERSION.SDK_INT>=34
            ?new String[]{permission(true),android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
            :new String[]{permission(video)},ACCESS);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==ACCESS){requesting=false;reload();}
    }
    private Uri collection(){return video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;}
    private void picker(){
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(video?"video/*":"audio/*")
            .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),71);}
        catch(ActivityNotFoundException e){toast("File picker unavailable");}
    }
    private ImageView control(Kind icon,String desc,Runnable action){
        ImageView v=symbol(icon,accent,21);v.setContentDescription(desc);v.setOnClickListener(x->action.run());return v;
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        video="Videos".equals(getIntent().getStringExtra("tool"));
        if(state!=null){
            selectedFolder=state.getString("folderId");
            folderSearch=state.getString("folderSearch","");
            folderPosition=state.getInt("folderPosition");
            recent=state.getBoolean("recent");byName=state.getBoolean("sort");
            moving=state.getParcelable("moving");destination=state.getString("destination");
            pendingName=state.getString("newName");
            if(pendingName!=null)pending=new Item(Uri.parse(state.getString("uri")),state.getString("oldName"),state.getLong("size"));
        }
        LinearLayout root=column();root.setFitsSystemWindows(true);root.setBackgroundColor(surface);
        LinearLayout head=row();head.setPadding(dp(14),dp(10),dp(14),dp(10));
        head.addView(control(Kind.BACK,"Back",this::onBackPressed),dp(48),dp(48));
        TextView title=label(libraryName(),24,ink,true);
        heading=title;title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(14),0,0,0);head.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        ImageView sort=control(Kind.SORT,"Sort and filter",()->{});
        sort.setOnClickListener(v->filters(v));head.addView(sort,dp(48),dp(48));
        LinearLayout.LayoutParams plus=new LinearLayout.LayoutParams(dp(48),dp(48));plus.leftMargin=dp(8);
        head.addView(control(Kind.FOLDER,"Open files with picker",this::picker),plus);
        root.addView(head);
        search=new EditText(this);search.setSingleLine();search.setBackground(round(card,18));
        search.setTextColor(ink);search.setTextSize(15);search.setHintTextColor(muted);
        search.setHint(video?"Search videos":"Search music and artists");
        search.setPadding(dp(18),0,dp(18),0);
        var params=new LinearLayout.LayoutParams(-1,dp(48));params.setMargins(dp(16),0,dp(16),0);
        root.addView(search,params);
        LinearLayout summary=row();summary.setPadding(dp(20),0,dp(16),0);
        status=label("",14,muted,true);status.setPadding(0,dp(12),dp(6),dp(10));
        summary.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        allFiles=label(allLabel(),14,accent,true);allFiles.setGravity(Gravity.CENTER);
        allFiles.setOnClickListener(v->openFolder(ALL));allFiles.setVisibility(View.GONE);
        create=label("＋ New folder",14,accent,true);create.setGravity(Gravity.CENTER);
        create.setOnClickListener(v->createFolder(null));create.setVisibility(View.GONE);
        summary.addView(create,dp(106),dp(48));
        summary.addView(allFiles,dp(88),dp(48));root.addView(summary);
        actions=column();actions.setPadding(dp(16),0,dp(16),0);root.addView(actions);
        grid=new GridView(this);grid.setNumColumns(getResources().getConfiguration().screenWidthDp>=600?3:2);
        grid.setPadding(dp(16),dp(6),dp(16),dp(22));grid.setVerticalSpacing(dp(12));grid.setHorizontalSpacing(dp(12));
        grid.setClipToPadding(false);grid.setAdapter(adapter);
        root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        if(state!=null)search.setText(state.getString("search",""));
        NoteEditor.watch(search,q->filter());
        if(!allowed()&&!prefs(this).getBoolean("asked"+permission(video),false))ask();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);out.putBoolean("recent",recent);out.putBoolean("sort",byName);
        out.putParcelable("moving",moving);out.putString("destination",destination);
        out.putString("folderId",selectedFolder);out.putString("folderSearch",folderSearch);
        out.putInt("folderPosition",folderPosition);
        out.putString("search",search.getText().toString());
        if(pending!=null){
            out.putString("newName",pendingName);out.putString("uri",pending.uri.toString());
            out.putString("oldName",pending.name);out.putLong("size",pending.size);
        }
    }
    @Override protected void onResume(){
        super.onResume();
        if(!requesting)reload();
        try{getContentResolver().registerContentObserver(collection(),true,observer);}catch(SecurityException ignored){}
    }
    @Override protected void onPause(){
        getContentResolver().unregisterContentObserver(observer);
        handler.removeCallbacks(refresh);super.onPause();
    }
    @Override protected void onDestroy(){
        ++generation;if(scan!=null)scan.cancel();
        handler.removeCallbacksAndMessages(null);worker.shutdownNow();artwork.shutdownNow();cache.evictAll();super.onDestroy();
    }
    private void filters(View anchor){
        PopupMenu p=new PopupMenu(this,anchor);
        p.getMenu().add("Newest first").setOnMenuItemClickListener(x->{byName=false;recent=false;reload();return true;});
        p.getMenu().add("Name A–Z").setOnMenuItemClickListener(x->{byName=true;recent=false;reload();return true;});
        if(selectedFolder==null)
            p.getMenu().add("Recently played").setOnMenuItemClickListener(x->{recent=true;search.setText("");reload();return true;});
        p.getMenu().add("Refresh").setOnMenuItemClickListener(x->{cache.evictAll();reload();return true;});
        p.show();
    }
    private void action(String text,Runnable onClick){
        TextView v=label(text,15,accent,true);v.setGravity(Gravity.CENTER);
        v.setBackground(frost(dp(18),light,accent));v.setMinHeight(dp(48));v.setOnClickListener(x->onClick.run());
        var p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(8);actions.addView(v,p);
    }
    private void reload(){
        if(isDestroyed()||isFinishing())return;
        int ticket=++generation;
        if(scan!=null)scan.cancel();
        actions.removeAllViews();scanning=false;
        if(!video&&PlaybackService.active)action("Now playing",()->startActivity(new Intent(this,PlayerActivity.class)));
        if(recent)action(video?"Video folders":"Music folders",()->{recent=false;search.setText("");reload();});
        if(!allowed()||recent){
            library.clear();subtitles.clear();folders.clear();cache.evictAll();
            if(!allowed()&&!recent){
                action("Allow "+(video?"video":"audio")+" access",this::ask);
                action("Manage permissions",()->{
                    try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
                    catch(ActivityNotFoundException e){toast("Open folio in Android settings");}
                });
                action("Open individual files",this::picker);
            }else library.addAll(history(this,video));
            filter();return;
        }
        if(limited())action("Manage selected videos",this::ask);
        scanning=true;
        if(limited()){library.clear();subtitles.clear();folders.clear();cache.evictAll();}
        filter();
        android.os.CancellationSignal signal=new android.os.CancellationSignal();scan=signal;
        worker.execute(()->{
            if(signal.isCanceled())return;
            List<Item> entries=new ArrayList<>();
            Map<Uri,String> descriptions=new HashMap<>();
            Map<String,Folder> groups=new LinkedHashMap<>();
            Uri base=collection();
            String[] columns={MediaStore.MediaColumns._ID,OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE,
                MediaStore.Audio.Media.DURATION,video?MediaStore.Video.Media.BUCKET_DISPLAY_NAME:MediaStore.Audio.Media.ARTIST};
            // Android 10+ exposes a relative directory and a storage volume for both libraries.
            boolean paths=android.os.Build.VERSION.SDK_INT>=29;
            columns=Arrays.copyOf(columns,paths?7:6);
            if(paths){
                columns[5]=MediaStore.MediaColumns.RELATIVE_PATH;
                columns[6]=MediaStore.MediaColumns.VOLUME_NAME;
            }else columns[5]=MediaStore.MediaColumns.DATA;
            Set<String> names=new HashSet<>(),duplicates=new HashSet<>();
            Map<String,Folder> targets=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for(String name:custom()){
                Folder folder=new Folder("custom:"+name,name,"folio",new ArrayList<>());
                groups.put(folder.id,folder);names.add(name);targets.put(home()+name+"/",folder);
            }
            String sort=MediaStore.MediaColumns.DATE_ADDED+" DESC, _id DESC";
            try(var c=getContentResolver().query(base,columns,null,null,sort,signal)){
                if(c==null)throw new IllegalStateException();
                while(c.moveToNext()){
                    if(signal.isCanceled())return;
                    Uri uri=ContentUris.withAppendedId(base,c.getLong(0));
                    String name=c.getString(1),extra=c.getString(4);
                    long bytes=c.isNull(2)?-1:c.getLong(2);
                    Item item=new Item(uri,name==null?"Untitled":name,bytes);
                    entries.add(item);
                    String path=c.getString(5);
                    if(!paths&&path!=null)path=new java.io.File(path).getParent();
                    String volume=paths?c.getString(6):null;
                    String fallback=video&&!TextUtils.isEmpty(extra)&&!"<unknown>".equals(extra)
                        ?extra:video?"Other videos":"Other music";
                    String key=String.valueOf(volume)+":"+(TextUtils.isEmpty(path)?"other:"+fallback:"path:"+path);
                    String assigned=paths?path:prefs(this).getString(assignment(uri),null);
                    Folder group=assigned==null?null:targets.get(paths?assigned:home()+assigned+"/");
                    if(group==null)group=groups.get(key);
                    if(group==null){
                        java.io.File dir=TextUtils.isEmpty(path)?null:new java.io.File(path);
                        String label=dir==null||dir.getName().isEmpty()?fallback:dir.getName();
                        String parent=dir==null?null:dir.getParent();
                        if(TextUtils.isEmpty(parent))parent="external_primary".equals(volume)?"Device":volume;
                        if(!names.add(label))duplicates.add(label);
                        group=new Folder(key,label,parent,new ArrayList<>());
                        groups.put(key,group);
                    }
                    group.files.add(item);
                    String duration=c.getInt(3)>0?PlayerActivity.time(c.getInt(3)):"";
                    if(extra!=null&&!extra.isEmpty()&&!"<unknown>".equals(extra))duration+=duration.isEmpty()?extra:"  ·  "+extra;
                    descriptions.put(uri,duration);
                }
                runOnUiThread(()->{
                    if(ticket!=generation||isDestroyed())return;
                    scanning=false;folders.clear();folders.putAll(groups);
                    duplicateNames.clear();duplicateNames.addAll(duplicates);
                    if(selectedFolder!=null&&!ALL.equals(selectedFolder)&&!folders.containsKey(selectedFolder)){
                        selectedFolder=null;search.setText("");
                    }
                    library.clear();library.addAll(entries);subtitles.clear();subtitles.putAll(descriptions);filter();
                });
            }catch(RuntimeException e){
                runOnUiThread(()->{
                    if(ticket!=generation||isDestroyed())return;
                    scanning=false;library.clear();folders.clear();filter();status.setText(getString(R.string.media_error));
                    action("Retry",this::reload);action("Open individual files",this::picker);
                });
            }
        });
    }
    private void filter(){
        String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();visibleFolders.clear();
        boolean overview=browsingFolders();
        Folder active=folders.get(selectedFolder);
        create.setVisibility(overview&&allowed()?View.VISIBLE:View.GONE);
        allFiles.setVisibility(overview&&allowed()&&!library.isEmpty()?View.VISIBLE:View.GONE);
        String caption=recent?"Recently played":overview?libraryName():ALL.equals(selectedFolder)?allLabel():
                active==null?libraryName():active.name;
        heading.setText(caption);
        String hint=overview?"Search folders":video?"Search videos":"Search music and artists";
        search.setHint(hint);
        if(overview){
            for(Folder f:folders.values())if(q.isEmpty()||f.name.toLowerCase(Locale.ROOT).contains(q))visibleFolders.add(f);
            if(byName)visibleFolders.sort(Comparator.comparing(Folder::name,String.CASE_INSENSITIVE_ORDER));
        }else{
            List<Item> source=recent||ALL.equals(selectedFolder)?library:
                    active==null?Collections.emptyList():active.files;
            for(Item i:source)if(q.isEmpty()||(i.name+" "+subtitles.getOrDefault(i.uri,"")).toLowerCase(Locale.ROOT).contains(q))shown.add(i);
            if(byName&&!recent)shown.sort(Comparator.comparing(Item::name,String.CASE_INSENSITIVE_ORDER));
        }
        int count=overview?visibleFolders.size():shown.size();
        String title=overview?(count==1?"1 folder":count+" folders"):
            recent?"Recently played":limited()?"Selected videos":byName?"A–Z":"Newest first";
        String message=scanning?"Loading library…":!recent&&!allowed()?"Allow access to show your device library here.":
            count==0?q.isEmpty()?active!=null?"Open a file’s ⋮ menu in "+allLabel()+" and choose Move to folder.":"No files here yet":overview?"No matching folders":"No matching files":
            overview?title:title+"  ·  "+count;
        status.setText(message);adapter.notifyDataSetChanged();
    }
    private void startAt(Item item){
        int index=shown.indexOf(item);
        if(index<0)return;
        List<Uri> queue=new ArrayList<>();
        for(int i=index;i<shown.size()&&queue.size()<100;i++)queue.add(shown.get(i).uri);
        play(this,queue,video);
    }
    private final class Cards extends BaseAdapter {
        @Override public int getCount(){return browsingFolders()?visibleFolders.size():shown.size();}
        @Override public Item getItem(int p){if(!browsingFolders())return shown.get(p);
            List<Item> files=visibleFolders.get(p).files;
            return files.isEmpty()?null:files.get(0);}
        @Override public long getItemId(int p){return p;}
        @Override public View getView(int position,View recycled,ViewGroup parent){
            Holder h=recycled==null?new Holder():(Holder)recycled.getTag();
            h.bind(getItem(position),browsingFolders()?visibleFolders.get(position):null);return h.tile;
        }
    }
    private final class Holder{
        final LinearLayout tile=column();
        final ImageView picture=new ImageView(MediaLibrary.this),more=symbol(Kind.MORE,ink,18);
        final TextView title=label("",14,ink,true),details=label("",12,muted,false);
        volatile Uri bound;
        Holder(){
            tile.setTag(this);tile.setPadding(dp(9),dp(9),dp(9),dp(11));
            tile.setBackground(frost(dp(21),light,video?0x57cbbb:0xfb719d));
            picture.setBackground(round(light?0x16ffffff:0x32000000,15));picture.setClipToOutline(true);
            tile.addView(picture,-1,dp(104));
            LinearLayout line=row();title.setLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(dp(4),dp(4),0,0);line.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            more.setBackground(null);line.addView(more,dp(42),dp(48));tile.addView(line);
            details.setSingleLine();details.setEllipsize(TextUtils.TruncateAt.END);details.setPadding(dp(4),0,0,0);tile.addView(details);
        }
        void bind(Item item,Folder folder){
            Uri uri=item==null?null:item.uri;bound=uri;if(item!=null)title.setText(item.name);
            more.setClickable(folder==null);more.setFocusable(false);
            if(folder!=null){
                int count=folder.files.size();
                title.setText(folder.name);
                String info=video?(count==1?"1 video":count+" videos"):(count==1?"1 track":count+" tracks");
                if(duplicateNames.contains(folder.name)&&!TextUtils.isEmpty(folder.parent))info+="  ·  "+folder.parent;
                details.setText(info);
                more.setImageDrawable(new FolioIcon(Kind.FOLDER,accent,dp(20)));
                more.setContentDescription(null);more.setOnClickListener(null);more.setClickable(false);
                tile.setOnClickListener(v->openFolder(folder.id));tile.setOnLongClickListener(null);
                tile.setLongClickable(false);
            }else{
                String extra=subtitles.getOrDefault(uri,"");
                details.setText(!extra.isEmpty()?extra:item.size>=0?size(item.size):"");
                more.setImageDrawable(new FolioIcon(Kind.MORE,ink,dp(18)));
                more.setContentDescription("Options for "+item.name);more.setOnClickListener(v->menu(v,item));
                tile.setOnClickListener(v->startAt(item));tile.setOnLongClickListener(v->{menu(more,item);return true;});
            }
            if(uri==null){
                picture.setScaleType(ImageView.ScaleType.CENTER);
                picture.setImageDrawable(new FolioIcon(Kind.FOLDER,accent,dp(40)));return;
            }
            android.graphics.Bitmap b=cache.get(uri);
            if(b!=null){display(b);return;}
            picture.setScaleType(ImageView.ScaleType.CENTER);
            picture.setImageDrawable(new FolioIcon(video?Kind.VIDEO:Kind.MUSIC,light?accent:video?0xff76e3d0:0xffff96b2,dp(34)));
            if(android.os.Build.VERSION.SDK_INT<29||artwork.isShutdown())return;
            artwork.execute(()->{
                if(bound!=uri||isDestroyed()||Thread.currentThread().isInterrupted())return;
                try{
                    var image=getContentResolver().loadThumbnail(uri,new android.util.Size(320,240),null);
                    runOnUiThread(()->{if(image!=null&&!isDestroyed()&&bound==uri){cache.put(uri,image);display(image);}});
                }catch(Exception|OutOfMemoryError ignored){}
            });
        }
        void display(android.graphics.Bitmap b){picture.setScaleType(ImageView.ScaleType.CENTER_CROP);picture.setImageBitmap(b);}
    }
    private static final int MOVE=74;
    private Uri moving;
    private String destination;
    private TextView create;
    private boolean physical(){return android.os.Build.VERSION.SDK_INT>=29;}
    private String home(){return video?"Movies/folio/":"Music/folio/";}
    private String folderKey(){return video?"folders.video":"folders.audio";}
    private String assignment(Uri uri){return folderKey()+"."+uri;}
    private Set<String> custom(){
        Set<String> set=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(prefs(this).getStringSet(folderKey(),Collections.emptySet()));
        return set;
    }
    static boolean validFolder(String name){
        return !name.isEmpty()&&name.length()<=60&&!name.startsWith(".")&&!name.endsWith(".")
            &&!name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")&&!name.contains("\n")&&!name.contains("\r");
    }
    private void createFolder(Item item){
        var input=new EditText(this);
        input.setHint("Folder name");input.setSingleLine();
        var box=column();box.setPadding(dp(22),dp(8),dp(22),0);box.addView(input);
        var d=new AlertDialog.Builder(this,light?android.R.style.Theme_Material_Light_Dialog_Alert:android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(video?"New video folder":"New music folder")
            .setMessage(physical()?home()+"  ·  Created on disk with the first file":"Organized inside folio only")
            .setView(box).setNegativeButton("Cancel",null).setPositiveButton(item==null?"Create":"Create & move",null).show();
        d.getWindow().setBackgroundDrawable(round(card,24));
        input.setTextColor(ink);input.setHintTextColor(muted);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=input.getText().toString().trim();
            if(!validFolder(name)){input.setError("Use 1–60 characters without path symbols or leading dots");return;}
            Set<String> names=custom();
            if(!names.add(name)){input.setError("Folder already exists");return;}
            prefs(this).edit().putStringSet(folderKey(),names).apply();
            d.dismiss();
            if(item==null){search.setText("");grid.setSelection(0);reload();}
            else move(item,name,false);
        });
    }
    private void chooseFolder(Item item){
        List<String> choices=new ArrayList<>();
        choices.add("＋  New folder");
        for(String name:custom()){
            Folder folder=folders.get("custom:"+name);
            if(folder==null||!folder.files.contains(item))choices.add(name);
        }
        var d=new AlertDialog.Builder(this,light?android.R.style.Theme_Material_Light_Dialog_Alert:android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(physical()?"Move file to "+home():"Move inside folio")
            .setItems(choices.toArray(new String[0]),(dialog,i)->{
                if(i==0)createFolder(item);else move(item,choices.get(i),false);
            }).setNegativeButton("Cancel",null).show();
        d.getWindow().setBackgroundDrawable(round(card,24));
    }
    private void move(Item item,String name,boolean approved){
        if(!validFolder(name)||!custom().contains(name)||!item.uri.toString().startsWith(collection()+"/"))return;
        if(!physical()){
            prefs(this).edit().putString(assignment(item.uri),name).apply();
            toast("Moved to "+name+" in folio");reload();return;
        }
        worker.execute(()->{
            try{
                ContentValues values=new ContentValues();
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,home()+name+"/");
                if(getContentResolver().update(item.uri,values,null,null)!=1)throw new IllegalStateException();
                runOnUiThread(()->{if(!isDestroyed()){toast("Moved to "+name);reload();}});
            }catch(SecurityException denied){
                if(approved){moveFailed();return;}
                try{
                    PendingIntent grant;
                    if(android.os.Build.VERSION.SDK_INT>=30)
                        grant=MediaStore.createWriteRequest(getContentResolver(),Collections.singletonList(item.uri));
                    else if(denied instanceof RecoverableSecurityException recovery)
                        grant=recovery.getUserAction().getActionIntent();
                    else{moveFailed();return;}
                    runOnUiThread(()->{
                        if(isDestroyed()||isFinishing()||moving!=null)return;
                        moving=item.uri;destination=name;
                        try{startIntentSenderForResult(grant.getIntentSender(),MOVE,null,0,0,0);}
                        catch(IntentSender.SendIntentException|RuntimeException ex){moving=null;destination=null;moveFailed();}
                    });
                }catch(RuntimeException e){moveFailed();}
            }catch(RuntimeException e){moveFailed();}
        });
    }
    private void moveFailed(){
        runOnUiThread(()->{if(!isDestroyed()){toast("Could not move this file. Check write access and the destination name.");reload();}});
    }
    private void menu(View v,Item item){
        var p=new PopupMenu(this,v);
        p.getMenu().add("Play").setOnMenuItemClickListener(x->{play(this,Collections.singletonList(item.uri),video);return true;});
        if(!recent)p.getMenu().add("Move to folder").setOnMenuItemClickListener(x->{chooseFolder(item);return true;});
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
        if(recent)p.getMenu().add("Remove from history").setOnMenuItemClickListener(x->{remember(this,video,item.uri,null);reload();return true;});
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
            writeName(item,name,false);
        });
    }
    private void writeName(Item item,String name,boolean confirmed){
        worker.execute(()->{
            try{
                Uri u;
                if(MediaStore.AUTHORITY.equals(item.uri.getAuthority())){
                    if(android.os.Build.VERSION.SDK_INT<29){
                        runOnUiThread(()->toast("Use the folder icon to open a writable document before renaming."));return;
                    }
                    ContentValues values=new ContentValues();values.put(OpenableColumns.DISPLAY_NAME,name);
                    if(getContentResolver().update(item.uri,values,null,null)!=1)throw new java.io.IOException();
                    u=item.uri;
                }else{
                    u=DocumentsContract.renameDocument(getContentResolver(),item.uri,name);
                    if(u==null)throw new java.io.IOException();
                    persist(this,u);
                }
                Item updated=describe(this,u);
                runOnUiThread(()->{
                    var pref=prefs(this);
                    int pos=pref.getInt("pos"+item.uri,0);
                    pref.edit().remove("pos"+item.uri).putInt("pos"+u,pos).apply();
                    for(Item i:history(this,video))if(i.uri.equals(item.uri)){remember(this,video,item.uri,updated);break;}
                    if(!isDestroyed()){cache.remove(item.uri);reload();}
                });
            }catch(SecurityException denied){
                if(confirmed||!MediaStore.AUTHORITY.equals(item.uri.getAuthority())){unavailable();return;}
                try{
                    PendingIntent approval;
                    if(android.os.Build.VERSION.SDK_INT>=30)
                        approval=MediaStore.createWriteRequest(getContentResolver(),Collections.singletonList(item.uri));
                    else if(android.os.Build.VERSION.SDK_INT>=29&&denied instanceof RecoverableSecurityException recovery)
                        approval=recovery.getUserAction().getActionIntent();
                    else{unavailable();return;}
                    runOnUiThread(()->{
                        if(isDestroyed()||isFinishing())return;
                        pending=item;pendingName=name;
                        try{startIntentSenderForResult(approval.getIntentSender(),WRITE,null,0,0,0);}
                        catch(IntentSender.SendIntentException|RuntimeException ex){pending=null;unavailable();}
                    });
                }catch(RuntimeException ex){unavailable();}
            }catch(Exception e){unavailable();}
        });
    }
    private void unavailable(){runOnUiThread(()->toast("Rename unavailable. Use the folder icon to reopen a writable file."));}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==MOVE&&moving!=null){
            if(result==RESULT_OK)move(new Item(moving,"",0),destination,true);
            moving=null;destination=null;
        }
        if(request==WRITE&&pending!=null){
            if(result==RESULT_OK)writeName(pending,pendingName,true);
            pending=null;pendingName=null;
        }
        if(request==71&&result==RESULT_OK&&data!=null)play(this,BatchActivity.uris(data),video);
    }
}
