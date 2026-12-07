package app.soundcircle.android;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.*;
import android.os.*;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final int BG=0xff15111c, DARK=0xff21182a, BORDER=0xff574360,
        INK=0xfffff8ff, MUTED=0xffcbb7d1, LILAC=0xffe3b9ff, PINK=0xfff997cf, GREEN=0xffa4e5bd;
    private static final int READ_AUDIO=101, CAMERA=102;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newFixedThreadPool(3);
    private final Player player = new Player(ui);
    private LinearLayout page;
    private String screen = "";
    private TextView status, title, play, clockText;
    private SeekBar progress;
    private ScannerView scanner;
    private EditText codeInput;
    private Room room;
    private Room.Peer peer;
    private Room.State latest;
    private boolean joining, busy, scrubbing;
    private int downloadedTrack, lifecycle, misses;
    private long offset, bestTrip = Long.MAX_VALUE, offsetAge;
    private File localFile;
    private final Runnable hostTick = new Runnable() {
        public void run() {
            if (room == null) return;
            Room.State s = room.snapshot();
            if (s.playing && player.ready() && s.at(s.now) >= player.duration()) {
                room.toggle(); room.seek(0); s = room.snapshot();
            }
            drawState(s, 0);
            ui.postDelayed(this, 300);
        }
    };
    private final Runnable guestTick = () -> pollGuest();

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        File[] stale = getCacheDir().listFiles();
        if (stale != null) for (File f : stale) if (f.getName().startsWith("sc-audio-")) f.delete();
        home();
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable bg(int color,int radius, int border) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if (border != 0) d.setStroke(dp(1), border); return d;
    }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView t=new TextView(this);
        t.setText(s); t.setTextColor(color); t.setTextSize(size);
        t.setFontFeatureSettings("tnum"); t.setLineSpacing(dp(2),1);
        if (bold) t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        return t;
    }
    private void put(View v, int margin) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(margin); page.addView(v,p);
    }
    private void center(View v,int size,int margin) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(size),dp(size));
        p.topMargin=dp(margin);p.gravity=Gravity.CENTER_HORIZONTAL;page.addView(v,p);
    }
    private TextView label(String value,int size,int color,int margin,boolean bold) {
        TextView t=text(value,size,color,bold); put(t,margin); return t;
    }
    private TextView centered(String value,int size,int color,int margin,boolean bold) {
        TextView t=label(value,size,color,margin,bold); t.setGravity(Gravity.CENTER); return t;
    }
    private TextView action(String name, boolean primary, Runnable task) {
        TextView t=text(name,16,primary?0xff251332:INK,true); t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(52)); t.setPadding(dp(14),dp(10),dp(14),dp(10));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40f9ddff),
                bg(primary?LILAC:DARK,20,primary?0:BORDER),null));
        t.setFocusable(true);t.setOnClickListener(v->task.run());
        t.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View v,android.view.accessibility.AccessibilityNodeInfo n) {
                super.onInitializeAccessibilityNodeInfo(v,n);n.setClassName(Button.class.getName());
            }
        });
        return t;
    }
    private void button(String name,boolean primary,int margin,Runnable task) { put(action(name,primary,task),margin); }

    private void base(String key,String heading, Runnable back) {
        if (scanner != null) { scanner.stop(); scanner=null; }
        screen=key;title=null;status=null;play=null;progress=null;clockText=null;
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff23182e,BG,0xff2a1829}));
        scroll.setOnApplyWindowInsetsListener((v, insets)->{
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime=insets.getInsets(WindowInsets.Type.ime());
                v.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
                return WindowInsets.CONSUMED;
            }
            return insets;
        });
        LinearLayout inner=new LinearLayout(this);inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        scroll.addView(inner,new ScrollView.LayoutParams(-1,-2));
        page = new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);
        int max=Math.min(getResources().getDisplayMetrics().widthPixels, dp(510));
        inner.addView(page,new LinearLayout.LayoutParams(max,-2));
        page.setPadding(dp(24),dp(14),dp(24),dp(30));
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);
        if(back!=null){
            TextView b=action("‹",false,back); b.setTextSize(25);b.setContentDescription("Back");
            bar.addView(b,new LinearLayout.LayoutParams(dp(50),dp(52)));
        } else {
            bar.addView(new Artwork(this,false),new LinearLayout.LayoutParams(dp(36),dp(36)));
        }
        TextView name=text(heading,21,INK,true); name.setPadding(dp(12),0,0,0);
        if(Build.VERSION.SDK_INT>=28) name.setAccessibilityHeading(true);bar.addView(name,new LinearLayout.LayoutParams(0,-2,1));put(bar,0);
        setContentView(scroll);
    }

    private int artSize(int max) {
        return Math.min(max, Math.max(135, (int)(getResources().getDisplayMetrics().widthPixels /
                getResources().getDisplayMetrics().density)-96));
    }
    private void home() {
        base("home","Sound Circle",null);
        center(new Artwork(this,false),artSize(255),30);
        centered("Play music together",29,INK,20,true);
        centered("One track. Every phone.",16,MUTED,8,false);
        button("Host a room",true,24,this::hostSetup);
        button("Join a room",false,12,this::joinScreen);
        centered("No internet needed on a shared Wi-Fi network",13,MUTED,22,false);
    }
    private void hostSetup() {
        base("setup","Host a room",this::home);
        centered("Bring the speakers together",25,INK,38,true);
        label("1. Turn on your phone’s hotspot, or use the same Wi-Fi as your friends.",16,MUTED,18,false);
        label("2. Ask friends to connect to that Wi-Fi, then share your room QR or code.",16,MUTED,12,false);
        button("Open hotspot settings",false,24,()->openSettings("android.settings.TETHER_SETTINGS"));
        button("Create room",true,12,this::createRoom);
        status=centered("",14,GREEN,12,false);
    }

    private void openSettings(String action) {
        try { startActivity(new Intent(action)); }
        catch (ActivityNotFoundException e) { startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)); }
    }
    private void createRoom() {
        if (room != null) { invite(); return; }
        try {
            room=new Room(Player::now); ui.post(hostTick); invite();
        } catch(IOException e) { status.setText("Could not create a room. Close any existing room and try again."); }
    }
    private void invite() {
        base("invite","Invite friends",()->{ if (localFile != null) playerScreen(); else leaveConfirm(); });
        boolean addressReady = hostAddress() != null;
        centered(addressReady?"●  Room ready":"●  Connect to Wi-Fi or turn on the hotspot",14,addressReady?GREEN:MUTED,22,true);
        String ip=hostAddress();
        if (ip != null) {
            ImageView image=new ImageView(this);
            image.setImageBitmap(qr("soundcircle://"+ip+"/"+room.code));
            image.setContentDescription("Room QR code. Manual room code "+room.code);
            image.setBackground(bg(0xfffaf4fb,22,0)); image.setPadding(dp(12),dp(12),dp(12),dp(12));
            center(image,artSize(230),18);
        }
        centered("ROOM CODE",12,PINK,18,true);
        centered(room.code.substring(0,3)+" "+room.code.substring(3),36,INK,3,true);
        button("Copy room code",false,10,()->{
            ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("Room code",room.code)); toast("Room code copied");
        });
        centered("Guests join your Wi-Fi first, then scan or enter the code.",14,MUTED,14,false);
        button("Refresh QR",false,12,this::invite);
        button("Continue to player",true,12,this::playerScreen);
    }
    private Bitmap qr(String value) {
        try {
            var matrix=new QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,480,480);
            int[] px=new int[480*480];
            for(int y=0;y<480;y++)for(int x=0;x<480;x++)px[y*480+x]=matrix.get(x,y)?0xff1c1225:0xfffaf4fb;
            return Bitmap.createBitmap(px,480,480,Bitmap.Config.ARGB_8888);
        } catch(com.google.zxing.WriterException e) { throw new IllegalStateException(e); }
    }

    private void joinScreen() {
        base("join","Join a room",()->{lifecycle++;joining=false;home();});
        centered("Join the host’s Wi-Fi first",21,INK,26,true);
        button("Open Wi-Fi settings",false,12,()->openSettings(Settings.ACTION_WIFI_SETTINGS));
        button("Scan the host’s QR code",true,16,()->{
            if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) camera();
            else requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);
        });
        label("Or enter room code",15,INK,26,true);
        codeInput=new EditText(this); codeInput.setSingleLine(true); codeInput.setHint("000 000");
        codeInput.setContentDescription("Six digit room code"); codeInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
        codeInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        codeInput.setTextColor(INK);codeInput.setHintTextColor(MUTED);codeInput.setTextSize(22);
        codeInput.setMinHeight(dp(52)); codeInput.setPadding(dp(14),dp(12),dp(14),dp(12));codeInput.setBackground(bg(DARK,14,BORDER));
        codeInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        codeInput.setOnEditorActionListener((v,id,event)->{
            if(id==android.view.inputmethod.EditorInfo.IME_ACTION_GO){ join(codeInput.getText().toString(),null);return true; }return false;
        });
        put(codeInput,8);
        button("Join room",false,12,()->join(codeInput.getText().toString(),null));
        status=centered("",14,GREEN,15,false);
    }
    private void camera() {
        base("scan","Scan QR code",this::joinScreen);
        centered("Point your camera at the host’s QR code",17,INK,22,true);
        scanner=new ScannerView(this,code->{
            Uri u=Uri.parse(code);
            String address=u.getHost(), pin=u.getLastPathSegment();
            joinScreen();
            join(pin,address);
        },()->{ joinScreen(); status.setText("Camera unavailable. Enter the room code instead.");});
        center(scanner,artSize(280),18);
        button("Enter room code instead",false,18,this::joinScreen);
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g) {
        super.onRequestPermissionsResult(r,p,g);
        if(r==CAMERA && "join".equals(screen)){
            if(g.length>0 && g[0]==PackageManager.PERMISSION_GRANTED) camera();
            else status.setText("Camera permission wasn’t granted. Enter the room code instead.");
        }
    }
    private void join(String code,String ip) {
        if(joining) return;
        if(code==null||!code.matches("[0-9]{6}")) { status.setText("Enter the six-digit room code.");return; }
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(page.getWindowToken(),0);
        joining=true;status.setText("Connecting…");int token=lifecycle;
        net.execute(()->{
            try {
                android.net.Network wifi=wifiNetwork();
                if(wifi==null) throw new IOException("Join Wi-Fi first");
                InetAddress addr;
                if(ip!=null){
                    if(!Pattern.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}", ip)) throw new IOException();
                    addr=InetAddress.getByName(ip);
                } else addr=Room.find(code,targets(wifi),Room.DISCOVERY,wifi::bindSocket);
                Room.Peer candidate=new Room.Peer(addr,Room.PORT,code,wifi.getSocketFactory());
                long before=Player.now();Room.State s=candidate.poll();long after=Player.now();
                ui.post(()->{
                    if(token!=lifecycle) { net.execute(()->{try{candidate.leave();}catch(IOException ignored){}}); return; }
                    joining=false; peer=candidate; bestTrip=Long.MAX_VALUE; observeClock(s,before,after);
                    playerScreen();drawState(s,offset); ui.post(guestTick);
                });
            } catch(IOException|IllegalArgumentException e){
                ui.post(()->{if(token==lifecycle){joining=false;status.setText("Couldn’t find the room. Connect to the host’s Wi-Fi, then check the code and retry.");}});
            }
        });
    }
    private void observeClock(Room.State s,long before,long after) {
        long trip=after-before;
        if(trip<bestTrip || after-offsetAge>12000) {
            bestTrip=trip;offset=s.now-((before+after)/2);offsetAge=after;
        }
    }

    private void pollGuest() {
        Room.Peer p=peer; if(p==null)return;
        net.execute(()->{
            try {
                long before=Player.now();Room.State s=p.poll();long after=Player.now();
                ui.post(()->{
                    if(peer!=p)return;
                    misses=0;observeClock(s,before,after);
                    if(s.track != downloadedTrack && !busy && s.track != 0) fetchTrack(p,s.track);
                    drawState(s,offset);ui.postDelayed(guestTick,320);
                });
            } catch(IOException e) {
                ui.post(()->{
                    if(peer!=p)return;
                    if(++misses>=2){ player.silence();if(status!=null)status.setText("Trying to reconnect to the host…"); }
                    ui.postDelayed(guestTick,850);
                });
            }
        });
    }
    private void fetchTrack(Room.Peer p,int track) {
        busy=true;player.release();
        net.execute(()->{
            File f=null;
            try {
                f=File.createTempFile("sc-audio-",".media",getCacheDir()); p.download(track,f); File received=f;
                ui.post(()->{
                    if(peer!=p) {received.delete();return;}
                    unlinkLocal();localFile=received;downloadedTrack=track;
                    player.load(received,()->{busy=false;if(latest!=null && latest.track==track)drawState(latest,offset);},
                        ()->{busy=false;if(status!=null) status.setText("This phone couldn’t play the file. Ask your host to choose another track.");});
                });
            } catch(IOException e) {
                if(f!=null)f.delete();
                ui.post(()->{if(peer==p){busy=false;if(status!=null)status.setText("Track transfer interrupted. Retrying…");}});
            }
        });
    }

    private void playerScreen() {
        boolean host=room!=null;
        base("player","Now playing",this::leaveConfirm);
        centered(host?"HOST":"LISTENER",13,LILAC,17,true);
        center(new Artwork(this,true),artSize(240),14);
        title=centered("No track selected",26,INK,14,true);
        status=centered(host?"Choose a track to start.":"Waiting for the host…",14,MUTED,6,false);
        progress=new SeekBar(this);progress.setMax(1);progress.setEnabled(host);
        progress.setContentDescription("Playback position");
        progress.setProgressTintList(ColorStateList.valueOf(PINK));
        progress.setThumbTintList(ColorStateList.valueOf(LILAC)); put(progress,8);
        clockText=centered("0:00 / 0:00",12,MUTED,0,false);
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int n,boolean user){if(user && clockText!=null)clockText.setText(format(n)+" / "+format(b.getMax()));}
            public void onStartTrackingTouch(SeekBar b){scrubbing=true;}
            public void onStopTrackingTouch(SeekBar b){scrubbing=false;if(room!=null&&player.ready())room.seek(b.getProgress());}
        });
        if(host){
            play=action("Play",true,()->{if(room!=null&&player.ready()){room.toggle();drawState(room.snapshot(),0);} else toast("Choose an audio file or play the sample.");});put(play,13);
            button("Choose local audio",false,12,()->{
                Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                picker.setType("audio/*");picker.addCategory(Intent.CATEGORY_OPENABLE);
                try{startActivityForResult(picker,READ_AUDIO);}catch(ActivityNotFoundException e){toast("No file picker is available.");}
            });
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,-2,1); first.rightMargin=dp(8);
            row.addView(action("Sample track",false,()->choose(null)),first);
            row.addView(action("Invite friends",false,this::invite),new LinearLayout.LayoutParams(0,-2,1));put(row,9);
        }
        button(host?"End room":"Leave room",false,12,this::leaveConfirm);
        if (latest!=null) drawState(latest,host?0:offset);
    }
    private void drawState(Room.State s,long off) {
        latest=s;
        boolean correct = room!=null || downloadedTrack==s.track;
        if(correct && s.track!=0 && player.ready() && !(room!=null && busy)) player.follow(s,off);
        if(!"player".equals(screen)) return;
        title.setText(s.title);
        String group=s.phones+" "+(s.phones==1?"phone":"phones")+" connected";
        if(busy) status.setText(room!=null?"Preparing track…":"Receiving track…");
        else if(s.track==0) status.setText(room==null?"Waiting for the host · "+group:group+" · Choose a track");
        else if(!player.ready()) status.setText("Audio unavailable · "+group);
        else status.setText(group+(s.playing && Player.now()+off<s.start?" · Starting together":""));
        if(play!=null) play.setText(s.playing?"Pause":"Play");
        if(!scrubbing){
            int d=player.duration();
            long current=Math.min(d,s.at(Player.now()+off));
            progress.setMax(Math.max(1,d));progress.setProgress((int)current);
            clockText.setText(format(current)+" / "+format(d));
        }
    }
    private static String format(long ms) { long n=ms/1000; return String.format(Locale.ROOT,"%d:%02d",n/60,n%60); }
    @Override protected void onActivityResult(int r,int result,Intent data) {
        super.onActivityResult(r,result,data);
        if(r==READ_AUDIO&&result==RESULT_OK&&data!=null&&data.getData()!=null)choose(data.getData());
    }
    private void choose(Uri uri) {
        Room active=room;
        if(active==null||busy)return;
        busy=true; if(status!=null)status.setText("Preparing track…");
        if(active.snapshot().playing)active.toggle();
        player.silence();
        net.execute(()->{
            File candidate=null;
            try {
                candidate=File.createTempFile("sc-audio-",".media",getCacheDir());
                String title=uri==null?"Night Drive":displayName(uri);
                try (InputStream source=uri==null?getAssets().open("night-drive.wav"):getContentResolver().openInputStream(uri);
                     OutputStream out=new FileOutputStream(candidate)){
                    if(source==null)throw new IOException();
                    int n,total=0;byte[] buf=new byte[16384];
                    while((n=source.read(buf))!=-1) {
                        total+=n;if(total>Room.MAX_BYTES)throw new IOException("Choose audio smaller than 30 MB.");
                        out.write(buf,0,n);
                    }
                    if(total==0)throw new IOException();
                }
                File selected=candidate;
                ui.post(()->{
                    if(room!=active){selected.delete();return;}
                    player.load(selected,()->{
                        busy=false;unlinkLocal();localFile=selected;active.select(title,selected);drawState(active.snapshot(),0);
                    },()->{
                        busy=false;selected.delete();
                        if(localFile!=null)player.load(localFile,()->{},()->{});
                        toast("This audio format couldn’t be played. Try MP3 or WAV.");
                    });
                });
            }catch(IOException|SecurityException e){
                if(candidate!=null)candidate.delete();
                ui.post(()->{if(room==active){busy=false;toast("Couldn’t open the track. Select audio under 30 MB.");}});
            }
        });
    }
    private String displayName(Uri uri) {
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()) {
                String s=c.getString(0);
                if(s!=null&&!s.trim().isEmpty())return s.substring(0,Math.min(100,s.length()));
            }
        }catch(RuntimeException ignored){}
        return "Local audio";
    }

    private android.net.Network wifiNetwork() {
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        for(android.net.Network n:cm.getAllNetworks()){
            NetworkCapabilities caps=cm.getNetworkCapabilities(n);
            if(caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return n;
        }
        return null;
    }
    private Collection<InetAddress> targets(android.net.Network wifi) throws IOException {
        Set<InetAddress> targets=new LinkedHashSet<>();
        ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        LinkProperties link=cm.getLinkProperties(wifi);
        if(link!=null)for(RouteInfo route:link.getRoutes()){
                InetAddress gateway=route.getGateway();
                if(gateway!=null&&Room.isLocal(gateway))targets.add(gateway);
        }
        for(NetworkInterface ni:Collections.list(NetworkInterface.getNetworkInterfaces())){
            if(!ni.isUp()||ni.isLoopback())continue;
            for(InterfaceAddress entry:ni.getInterfaceAddresses()){
                if(entry.getBroadcast()!=null&&Room.isLocal(entry.getAddress()))targets.add(entry.getBroadcast());
            }
        }
        targets.add(InetAddress.getByName("255.255.255.255"));
        return targets;
    }

    private String hostAddress() {
        try {
            String fallback=null;int best=-1;
            for(NetworkInterface ni:Collections.list(NetworkInterface.getNetworkInterfaces())){
                if(!ni.isUp()||ni.isLoopback())continue;
                String name=ni.getName().toLowerCase(Locale.ROOT);
                if(name.startsWith("rmnet")||name.startsWith("tun")||name.startsWith("clat"))continue;
                for(InetAddress a:Collections.list(ni.getInetAddresses())){
                    if(!Room.isLocal(a)||a.isLoopbackAddress()||a.isLinkLocalAddress())continue;
                    int score=name.contains("ap")||name.contains("soft")?3:name.startsWith("wlan")||name.startsWith("wifi")?2:0;
                    if(score>best){best=score;fallback=a.getHostAddress();}
                }
            }
            return fallback;
        }catch(SocketException e){return null;}
    }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }
    private void leaveConfirm() {
        new AlertDialog.Builder(this).setTitle(room!=null?"End this room?":"Leave this room?")
            .setMessage(room!=null?"Playback will stop for your listeners.":"Playback will stop on this phone.")
            .setNegativeButton("Cancel",null).setPositiveButton(room!=null?"End room":"Leave",(d,w)->{clearRoom();home();}).show();
    }
    private void unlinkLocal() {if(localFile!=null)localFile.delete();localFile=null;}
    private void clearRoom() {
        lifecycle++; joining=false;busy=false;misses=0;downloadedTrack=0;latest=null;scrubbing=false;
        ui.removeCallbacks(hostTick);ui.removeCallbacks(guestTick);
        if(room!=null){room.close();room=null;}
        Room.Peer old=peer;peer=null;
        if(old!=null)net.execute(()->{try{old.leave();}catch(IOException ignored){}});
        player.release();unlinkLocal();
    }
    @Override public void onBackPressed() {
        switch(screen){
            case "player": case "invite": leaveConfirm();break;
            case "scan":joinScreen();break;
            case "join":lifecycle++;joining=false;home();break;
            case "setup":home();break;
            default: super.onBackPressed();
        }
    }
    @Override protected void onPause() {
        super.onPause();
        if(scanner!=null)scanner.stop();
    }
    @Override protected void onResume() {
        super.onResume();
        if("scan".equals(screen)&&scanner!=null)camera();
    }
    @Override protected void onDestroy() { clearRoom();net.shutdown();super.onDestroy(); }

    private static final class Artwork extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean album;
        Artwork(Context c,boolean album){super(c);this.album=album;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float s=Math.min(getWidth(),getHeight());float m=s/2;
            if(album){
                p.setShader(new LinearGradient(0,0,s,s,new int[]{0xff503874,0xffbc657e,0xffffaa82,0xff332344},null,Shader.TileMode.CLAMP));
                c.drawRoundRect(0,0,s,s,s*.09f,s*.09f,p);p.setShader(null);
                p.setColor(0xfffcc48b);c.drawCircle(m,s*.35f,s*.135f,p);
                p.setColor(0xff3d2653);
                Path horizon=new Path();horizon.moveTo(0,s*.49f);horizon.lineTo(s*.22f,s*.44f);
                horizon.lineTo(m,s*.55f);horizon.lineTo(s*.72f,s*.46f);horizon.lineTo(s,s*.52f);
                horizon.lineTo(s,s*.86f);horizon.lineTo(0,s*.86f);horizon.close();c.drawPath(horizon,p);
                c.save();c.translate(0,s*.32f);c.scale(1,.53f,m,m);
            }
            float r=s*(album?.39f:.48f);
            p.setShader(new SweepGradient(m,m,new int[]{0xfff5ad84,0xffe278ae,0xff754bb8,0xffed87b4,0xfff5ad84},null));
            c.drawCircle(m,m,r,p);p.setShader(null);
            for(int i=0;i<11;i++){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,s*.0035f));
                p.setColor(i%3==0?0x9bfff0f7:0x55ffaeea);c.drawCircle(m,m,r*(.94f-i*.063f),p);
            }
            p.setStyle(Paint.Style.FILL);p.setColor(0xff382044);c.drawCircle(m,m,r*.245f,p);
            p.setColor(0xffffc6a9);c.drawCircle(m,m,r*.084f,p);
            if(album)c.restore();
        }
    }
}
