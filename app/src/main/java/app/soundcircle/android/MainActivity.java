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
    private boolean joining, busy, scrubbing, waitForPhones, playAfterLoad;
    private int downloadedTrack, hostTrack, lifecycle, misses;
    private long offset, bestTrip = Long.MAX_VALUE, offsetAge, lastTest;
    private String connectionHint = "", failedTrackHint = "";
    private TextView queueStatus, controlStatus, guestNext;
    private android.net.Network guestWifi;
    private String joinCode, joinAddress;
    private boolean retryAfterWifi;
    private final Map<Integer, File> received = new HashMap<>();
    private final Map<Integer, Integer> transfers = new HashMap<>();
    private final Set<Integer> fetching = new HashSet<>();
    private final Map<File, PlaylistStore.Entry> localEntries = new LinkedHashMap<>();
    private final List<File> hostFiles = new ArrayList<>();
    private PlaylistStore playlists;
    private static final int PICK_QUEUE=103, PICK_REQUEST=104;
    private final Runnable hostTick = new Runnable() {
        public void run() {
            if (room == null) return;
            Room.State s = room.snapshot();
            if (s.track != 0 && s.track != hostTrack && !busy) loadHostTrack(s.track);
            if (waitForPhones && player.ready() && !busy && room.allReady()) {
                waitForPhones=false;
                if (!s.playing) room.toggle();
                s=room.snapshot();
            }
            if (s.playing && hostTrack==s.track && player.ready() && !busy && s.at(s.now) >= player.duration()) {
                if (!nextTrack(true)) {room.toggle();room.seek(0);}
                s=room.snapshot();
            }
            drawState(s, 0);
            ui.postDelayed(this, 250);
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
        playlists=new PlaylistStore(this);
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
        screen=key;title=null;status=null;play=null;progress=null;clockText=null;queueStatus=null;controlStatus=null;guestNext=null;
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
            room=new Room(Player::now,getCacheDir()); startPlaybackService(); ui.post(hostTick); invite();
        } catch(IOException e) { status.setText("Could not create a room. Close any existing room and try again."); }
    }
    private void invite() {
        base("invite","Invite friends",()->{ if (hostTrack != 0) playerScreen(); else leaveConfirm(); });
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
        base("join","Join a room",()->{lifecycle++;joining=false;retryAfterWifi=false;home();});
        centered("Join the host’s Wi-Fi first",21,INK,26,true);
        button("Open Wi-Fi settings",false,12,()->{retryAfterWifi=joinCode!=null;openSettings(Settings.ACTION_WIFI_SETTINGS);});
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
        joinCode=code;joinAddress=ip;joining=true;status.setText("Connecting…");int token=lifecycle;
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
                long before=Player.now();Room.State s=candidate.poll(phoneName(),0,0,0,0);long after=Player.now();
                ui.post(()->{
                    if(token!=lifecycle) { net.execute(()->{try{candidate.leave();}catch(IOException ignored){}}); return; }
                    joining=false; peer=candidate; guestWifi=wifi; bestTrip=Long.MAX_VALUE; observeClock(s,before,after); startPlaybackService();
                    playerScreen();drawState(s,offset); ui.post(guestTick);
                });
            } catch(IOException|IllegalArgumentException e){
                ui.post(()->{if(token==lifecycle){joining=false;status.setText(e.getMessage()==null?"Couldn’t find the room. Check Wi-Fi and the room code.":e.getMessage());}});
            }
        });
    }
    private void observeClock(Room.State s,long before,long after) {
        long trip=after-before;
        if(trip<bestTrip || after-offsetAge>12000) {
            bestTrip=trip;offset=s.now-((before+after)/2);offsetAge=after;
        }
    }

    private String phoneName() {
        String name=Build.MODEL==null?"Listener":Build.MODEL.trim();
        return name.isEmpty()?"Listener":name.substring(0,Math.min(40,name.length()));
    }
    private int transferPercent(int track) { return transfers.getOrDefault(track,0); }
    private void pollGuest() {
        Room.Peer p=peer; if(p==null)return;
        Room.State current=latest;
        int track=current==null?0:current.track, next=current==null?0:current.nextTrack;
        int percent=track!=0 && downloadedTrack==track && player.ready()?100:Math.min(99,transferPercent(track));
        int nextPercent=transferPercent(next), token=lifecycle;
        android.net.Network previous=guestWifi;
        net.execute(()->{
            android.net.Network wifi=wifiNetwork();
            try {
                if(wifi==null)throw new IOException("Wi-Fi disconnected");
                Room.Peer route=wifi.equals(previous)?p:p.withSocketFactory(wifi.getSocketFactory());
                long before=Player.now();
                Room.State st=route.poll(phoneName(),track,percent,next,nextPercent);
                long after=Player.now();
                ui.post(()->{
                    if(token!=lifecycle||peer==null)return;
                    peer=route;guestWifi=wifi;misses=0;connectionHint="";observeClock(st,before,after);
                    latest=st;
                    if(st.track!=0 && st.track!=downloadedTrack){
                        player.release();downloadedTrack=st.track;failedTrackHint="";
                        if(received.containsKey(st.track)) openReceived(st.track);
                    }
                    if(st.track!=0 && !received.containsKey(st.track)) fetchTrack(route,st.track);
                    if(st.nextTrack!=0 && !received.containsKey(st.nextTrack) && (st.track==0 || received.containsKey(st.track)))
                        fetchTrack(route,st.nextTrack);
                    Iterator<Map.Entry<Integer,File>> files=received.entrySet().iterator();
                    while(files.hasNext()) {
                        Map.Entry<Integer,File> f=files.next();
                        if(f.getKey()!=st.track && f.getKey()!=st.nextTrack){f.getValue().delete();files.remove();}
                    }
                    transfers.keySet().removeIf(k->k!=st.track&&k!=st.nextTrack);
                    drawState(st,offset);ui.postDelayed(guestTick,320);
                });
            } catch(IOException e) {
                ui.post(()->{
                    if(token!=lifecycle||peer==null)return;
                    if(++misses>=2){
                        player.silence();
                        connectionHint=wifi==null?"Wi-Fi disconnected. Rejoin the host’s network."
                            :!wifi.equals(previous)?"Wi-Fi changed. Rejoin the host’s network."
                            :"Host not responding. Ask if the room is still open.";
                        if(status!=null)status.setText(connectionHint);
                        PlaybackService.update(latest==null?"Sound Circle":latest.title,false,false);
                    }
                    ui.postDelayed(guestTick,850);
                });
            }
        });
    }
    private void openReceived(int track) {
        File f=received.get(track);
        if(f==null)return;
        player.load(f,()->{if(latest!=null && latest.track==track && connectionHint.isEmpty())drawState(latest,offset);},
            ()->{failedTrackHint="This phone couldn’t play the file. Try another track.";transfers.put(track,0);
                if(status!=null)status.setText(failedTrackHint);});
    }
    private void fetchTrack(Room.Peer route,int track) {
        if(!fetching.add(track))return;
        int token=lifecycle;
        net.execute(()->{
            File f=null;
            try {
                f=File.createTempFile("sc-audio-",".media",getCacheDir());
                route.download(track,f,n->ui.post(()->{if(token==lifecycle)transfers.put(track,n);}));
                File downloaded=f;
                ui.post(()->{
                    if(token!=lifecycle){downloaded.delete();return;}
                    fetching.remove(track);
                    if(latest==null || (track!=latest.track && track!=latest.nextTrack)){downloaded.delete();return;}
                    received.put(track,downloaded);transfers.put(track,100);
                    if(track==latest.track)openReceived(track);
                });
            } catch(IOException e) {
                if(f!=null)f.delete();
                ui.post(()->{if(token==lifecycle){fetching.remove(track);transfers.put(track,0);}});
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
            public void onStopTrackingTouch(SeekBar b){scrubbing=false;if(latest==null||!canControl(latest))return;if(room!=null&&player.ready())room.seek(b.getProgress());else if(peer!=null)remoteControl("seek",b.getProgress());}
        });
        play=action("Play",true,this::playControl);put(play,13);
        if(host){
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams first=new LinearLayout.LayoutParams(0,-2,1);first.rightMargin=dp(8);
            row.addView(action("Choose track",false,()->pickAudio(READ_AUDIO)),first);
            row.addView(action("Add to queue",false,()->pickAudio(PICK_QUEUE)),new LinearLayout.LayoutParams(0,-2,1));put(row,10);
            button("Queue & song requests",false,10,this::queueDialog);
            button("Saved playlists",false,10,this::playlistDialog);
            button("Phones, sync & room lock",false,10,this::roomDialog);
            button("Invite friends",false,10,this::invite);
        } else {
            button("Request a song",false,10,()->pickAudio(PICK_REQUEST));
            button("Open Wi-Fi settings",false,10,()->openSettings(Settings.ACTION_WIFI_SETTINGS));
        }
        queueStatus=centered("",13,MUTED,10,false);
        controlStatus=centered("",13,LILAC,6,true);
        if (!host) {guestNext=action("Next queued track",false,()->remoteControl("next",0));guestNext.setVisibility(View.GONE);put(guestNext,10);}
        button("Speaker settings",false,10,this::speakerSettings);
        button(host?"End room":"Leave room",false,12,this::leaveConfirm);
        if (latest!=null) drawState(latest,host?0:offset);
        else if (host) drawState(room.snapshot(),0);
    }

    private void pickAudio(int purpose) {
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.setType("audio/*");picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {startActivityForResult(picker,purpose);}
        catch(ActivityNotFoundException e){toast("No audio file picker is available.");}
    }
    private void startPlaybackService() {
        if(!PlaybackService.start(this,this::notificationControl,()->{clearRoom();home();}))
            toast("Screen-off playback isn’t available for this room.");
    }
    private void notificationControl() {
        if(room==null){remoteControl("toggle",0);return;}
        Room.State s=room.snapshot();
        if(canControl(s)&&hostTrack==s.track&&player.ready()&&!busy){
            waitForPhones=false;
            room.toggle();
            drawState(room.snapshot(),0);
        }
    }
    private boolean canControl(Room.State s) {
        return room!=null?s.controller==null||s.controller.isEmpty():peer!=null&&peer.id.equals(s.controller)&&connectionHint.isEmpty();
    }
    private void playControl() {
        if(room==null){remoteControl("toggle",0);return;}
        Room.State s=room.snapshot();
        if(!canControl(s)){toast("Reclaim playback controls in Phones & room.");return;}
        if(waitForPhones){waitForPhones=false;drawState(s,0);return;}
        if(s.track==0||!player.ready()||busy){toast("Choose an audio file or play the sample.");return;}
        if(s.playing||room.allReady()){room.toggle();drawState(room.snapshot(),0);return;}
        new AlertDialog.Builder(this).setTitle("Some phones are still loading")
            .setMessage("Start with the phones that are ready, or wait for everyone.")
            .setPositiveButton("Wait for everyone",(d,w)->{if(room!=null){waitForPhones=true;drawState(room.snapshot(),0);}})
            .setNeutralButton("Start now",(d,w)->{if(room!=null&&!room.snapshot().playing)room.toggle();})
            .setNegativeButton("Cancel",null).show();
    }
    private void remoteControl(String command,long ms) {
        Room.Peer p=peer;
        if(p==null || latest==null || !canControl(latest)){toast("The host controls playback.");return;}
        int token=lifecycle;
        net.execute(()->{try{p.control(command,ms);}catch(IOException e){
            ui.post(()->{if(token==lifecycle)toast("Couldn’t change playback. Check your connection.");});
        }});
    }
    private boolean nextTrack(boolean playNext) {
        if(room==null || !room.advance())return false;
        waitForPhones=false;playAfterLoad=playNext;loadHostTrack(room.snapshot().track);pruneHostFiles(room);return true;
    }
    private void loadHostTrack(int id) {
        Room active=room;
        Room.Track track=active.current();
        if(track==null || track.id!=id)return;
        busy=true;hostTrack=id;failedTrackHint="";
        player.load(track.file,()->{
            if(room!=active)return;
            busy=false;
            if(playAfterLoad && active.snapshot().track==id&&!active.snapshot().playing)active.toggle();
            playAfterLoad=false;drawState(active.snapshot(),0);
        },()->{
            if(room!=active)return;
            busy=false;playAfterLoad=false;failedTrackHint="This audio couldn’t be played. Try MP3 or WAV.";
            if(active.snapshot().playing)active.toggle();
        });
    }
    private void drawState(Room.State s,long off) {
        latest=s;
        boolean host=room!=null, correct=host?hostTrack==s.track:downloadedTrack==s.track;
        if(correct && s.track!=0 && player.ready() && !busy && connectionHint.isEmpty())player.follow(s,off);
        if(s.testAt>0 && s.testAt!=lastTest){
            lastTest=s.testAt;
            String target=s.testTarget==null?"":s.testTarget;
            if(target.isEmpty()||(host&&"host".equals(target))||(peer!=null&&peer.id.equals(target))) {
                if (s.testAt-off>=Player.now()-100) player.testClicks(s.testAt-off);
            }
        }
        boolean controller=canControl(s);
        PlaybackService.update(s.title,s.playing&&connectionHint.isEmpty(),controller&&player.ready());
        if(!"player".equals(screen)) return;
        title.setText(s.title);
        String group=s.phones+" "+(s.phones==1?"phone":"phones")+" connected";
        if(!connectionHint.isEmpty())status.setText(connectionHint);
        else if(!failedTrackHint.isEmpty())status.setText(failedTrackHint);
        else if(waitForPhones)status.setText("Waiting for all phones · "+group);
        else if(busy)status.setText("Preparing track…");
        else if(s.track==0)status.setText(host?group+" · Choose a track":"Waiting for the host · "+group);
        else if(!player.ready())status.setText(host?"Audio unavailable · "+group:transferPercent(s.track)==100?"Preparing received audio…":"Loading track · "+transferPercent(s.track)+"%");
        else status.setText(group+(s.playing && Player.now()+off<s.start?" · Starting together":""));
        queueStatus.setText(s.nextTrack==0?"Queue is empty":"Up next: "+s.nextTitle+(host?"":" · "+transferPercent(s.nextTrack)+"% loaded"));
        controlStatus.setText(controller?(host?"You control playback":"Host handed you playback controls"):
            (host?"A listener controls playback":"The host controls playback"));
        play.setVisibility(controller?View.VISIBLE:View.GONE);
        play.setText(waitForPhones?"Cancel waiting":s.playing?"Pause":"Play");
        progress.setEnabled(controller);
        if(guestNext!=null)guestNext.setVisibility(controller&&s.nextTrack!=0?View.VISIBLE:View.GONE);
        if(!scrubbing){
            int duration=correct?player.duration():0;
            long pos=Math.min(duration,s.at(Player.now()+off));
            progress.setMax(Math.max(1,duration));progress.setProgress((int)pos);
            clockText.setText(format(pos)+" / "+format(duration));
        }
    }
    private static String format(long ms) { long n=ms/1000; return String.format(Locale.ROOT,"%d:%02d",n/60,n%60); }

    @Override protected void onActivityResult(int r,int result,Intent data) {
        super.onActivityResult(r,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(r==READ_AUDIO||r==PICK_QUEUE) importTracks(Collections.singletonList(new PlaylistStore.Entry(uri,displayName(uri))),r==READ_AUDIO);
        else if(r==PICK_REQUEST){
            String name=displayName(uri);
            new AlertDialog.Builder(this).setTitle("Send song request?")
                .setMessage("This shares a copy of “"+name+"” with the room host over your local network. Only share audio you have permission to share.")
                .setPositiveButton("Send request",(d,w)->requestSong(uri,name))
                .setNegativeButton("Cancel",null).show();
        }
    }
    private File copyLocal(PlaylistStore.Entry entry) throws IOException {
        File candidate=File.createTempFile("sc-audio-",".media",getCacheDir());
        boolean ok=false;
        try (InputStream in=entry.uri==null?getAssets().open("night-drive.wav"):getContentResolver().openInputStream(entry.uri);
             OutputStream out=new FileOutputStream(candidate)){
            if(in==null)throw new IOException("Audio file unavailable");
            byte[] buf=new byte[16384];int n,total=0;
            while((n=in.read(buf))!=-1){
                total+=n;if(total>Room.MAX_BYTES)throw new IOException("Choose audio under 30 MB");
                out.write(buf,0,n);
            }
            if(total==0)throw new IOException("Empty audio file");
            ok=true;return candidate;
        }finally{if(!ok)candidate.delete();}
    }
    private void importTracks(List<PlaylistStore.Entry> entries,boolean replaceCurrent) {
        Room active=room;
        if(active==null||entries.isEmpty())return;
        int token=lifecycle;
        pruneHostFiles(active);
        int available=20-hostFiles.size();
        if(importing){toast("A track is already being imported.");return;}
        if(available<=0){toast("The local queue is full.");return;}
        importing=true;
        net.execute(()->{
            ArrayList<File> files=new ArrayList<>();
            ArrayList<PlaylistStore.Entry> copied=new ArrayList<>();
            for(PlaylistStore.Entry entry:entries){
                if(files.size()>=available)break;
                try{files.add(copyLocal(entry));copied.add(entry);}catch(IOException|SecurityException ignored){}
            }
            ui.post(()->{
                if(token!=lifecycle){for(File f:files)f.delete();return;}
                importing=false;
                if(files.isEmpty()){toast("Couldn’t open the audio. Choose an accessible file under 30 MB.");return;}
                boolean select=replaceCurrent||active.snapshot().track==0;
                boolean selected=false;
                for(int i=0;i<files.size();i++){
                    File f=files.get(i);PlaylistStore.Entry entry=copied.get(i);
                    if(select && i==0){
                        waitForPhones=false;playAfterLoad=false;
                        active.select(entry.title,f);selected=true;saveLocalReference(f,entry);
                    } else {
                        if(active.enqueue(entry.title,f))saveLocalReference(f,entry);else f.delete();
                    }
                }
                if(selected)loadHostTrack(active.snapshot().track);
                pruneHostFiles(active);
                toast(files.size()<entries.size()?"Some tracks could not be added.":"Added audio to the room.");
            });
        });
    }
    private boolean importing;
    private void saveLocalReference(File file,PlaylistStore.Entry entry) {
        hostFiles.add(file);localEntries.put(file,entry);
    }
    private void pruneHostFiles(Room active) {
        Set<File> retained=new HashSet<>();
        Room.Track current=active.current();
        if(current!=null)retained.add(current.file);
        for(Room.Track track:active.queue())retained.add(track.file);
        for(Iterator<File> files=hostFiles.iterator();files.hasNext();){
            File f=files.next();
            if(!retained.contains(f)){f.delete();localEntries.remove(f);files.remove();}
        }
    }
    private void requestSong(Uri uri,String title) {
        Room.Peer p=peer;if(p==null)return;
        int token=lifecycle;
        toast("Sending song request to the host…");
        net.execute(()->{
            File f=null;String result;
            try{f=copyLocal(new PlaylistStore.Entry(uri,title));p.suggest(title,f);result="Song request sent.";}
            catch(IOException|SecurityException e){result="Couldn’t send the request. Check the room connection and file size.";}
            finally{if(f!=null)f.delete();}
            String finalResult=result;
            ui.post(()->{if(token==lifecycle)toast(finalResult);});
        });
    }

    private void queueDialog() {
        if(room==null)return;
        Room active=room;
        List<Room.Track> queue=active.queue();List<Room.Request> requests=active.requests();
        ArrayList<String> rows=new ArrayList<>();
        rows.add("Play Night Drive sample"); rows.add("Add an audio file");
        if(!queue.isEmpty())rows.add("Skip to next: "+queue.get(0).title);
        for(int i=0;i<queue.size();i++)rows.add((i+1)+". "+queue.get(i).title);
        for(Room.Request req:requests)rows.add("Request · "+req.title);
        new AlertDialog.Builder(this).setTitle("Queue & song requests").setItems(rows.toArray(new String[0]),(d,which)->{
            if(room!=active)return;
            if(which==0){importTracks(Collections.singletonList(new PlaylistStore.Entry(null,"Night Drive")),true);return;}
            if(which==1){pickAudio(PICK_QUEUE);return;}
            int first=queue.isEmpty()?2:3;
            if(which==2&&!queue.isEmpty()){
                if(canControl(active.snapshot()))nextTrack(active.snapshot().playing);else toast("Reclaim playback controls first.");
            } else if(which>=first+queue.size()){
                Room.Request request=requests.get(which-first-queue.size());
                new AlertDialog.Builder(this).setTitle(request.title)
                    .setMessage("Add this requested song to the room’s queue?")
                    .setPositiveButton("Add to queue",(x,y)->{if(room==active&&active.approve(request.id)){
                        if(active.snapshot().track==0)nextTrack(false);toast("Request added to the queue.");
                    }else toast("Can’t add that request right now.");})
                    .setNeutralButton("Decline",(x,y)->{if(room==active)active.reject(request.id);})
                    .setNegativeButton("Cancel",null).show();
            }else toast("Queued: "+queue.get(which-first).title);
        }).setNegativeButton("Close",null).show();
    }
    private void playlistDialog() {
        if(room==null)return;
        List<String> names=playlists.names();
        ArrayList<String> choices=new ArrayList<>();choices.add("Save current track and queue");choices.addAll(names);
        new AlertDialog.Builder(this).setTitle("Saved playlists").setItems(choices.toArray(new String[0]),(d,i)->{
            if(i==0){savePlaylist();return;}
            String name=names.get(i-1);
            List<PlaylistStore.Entry> entries=playlists.load(name);
            StringBuilder summary=new StringBuilder();
            for(PlaylistStore.Entry entry:entries)summary.append("• ").append(entry.title).append('\n');
            new AlertDialog.Builder(this).setTitle(name).setMessage(summary.length()==0?"No available tracks.":summary)
                .setPositiveButton("Add to queue",(x,y)->importTracks(entries,false))
                .setNeutralButton("Delete",(x,y)->new AlertDialog.Builder(this).setTitle("Delete saved playlist?")
                    .setMessage("Your original audio files won’t be deleted.")
                    .setPositiveButton("Delete",(j,k)->{try{playlists.delete(name);toast("Playlist deleted.");}
                    catch(IOException e){toast(e.getMessage());}}).setNegativeButton("Cancel",null).show())
                .setNegativeButton("Cancel",null).show();
        }).setNegativeButton("Close",null).show();
    }
    private void savePlaylist() {
        if(room==null)return;
        ArrayList<PlaylistStore.Entry> entries=new ArrayList<>();
        Room.Track current=room.current();
        if(current!=null&&localEntries.containsKey(current.file))entries.add(localEntries.get(current.file));
        for(Room.Track t:room.queue())if(localEntries.containsKey(t.file))entries.add(localEntries.get(t.file));
        if(entries.isEmpty()){toast("Add local audio or the sample first. Guest requests aren’t saved.");return;}
        EditText input=new EditText(this);input.setSingleLine();input.setHint("Playlist name");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        new AlertDialog.Builder(this).setTitle("Save a playlist").setMessage("Saves "+entries.size()+" local tracks on this phone. Guest requests aren’t saved.")
            .setView(input).setPositiveButton("Save",(d,w)->{
                try{playlists.save(input.getText().toString(),entries);toast("Playlist saved.");}
                catch(IOException e){toast(e.getMessage());}
            }).setNegativeButton("Cancel",null).show();
    }

    private void roomDialog() {
        Room active=room;if(active==null)return;
        Room.State s=active.snapshot();List<Room.Member> phones=active.listeners();
        List<String> rows=new ArrayList<>();
        rows.add(s.locked?"Unlock room":"Lock room");
        rows.add("Test sync · all phones");rows.add("Speaker placement & individual checks");
        if(s.controller!=null&&!s.controller.isEmpty())rows.add("Reclaim playback controls");else rows.add("Hand off playback controls");
        for(Room.Member m:phones){
            String listening=s.track==0?"Connected":m.currentTrack==s.track?(m.currentPercent==100?"Ready":m.currentPercent+"% loaded"):"Loading";
            if(s.nextTrack!=0 && m.nextTrack==s.nextTrack)listening+=" · Next "+m.nextPercent+"%";
            rows.add(m.name+" · "+listening);
        }
        for(Room.Member m:active.recentListeners())if(!phones.contains(m))rows.add(m.name+" · Not responding");
        new AlertDialog.Builder(this).setTitle("Phones & room").setItems(rows.toArray(new String[0]),(d,i)->{
            if(room!=active)return;
            if(i==0){active.setLocked(!s.locked);toast(s.locked?"Room unlocked.":"Room locked to new listeners.");}
            if(i==1){active.testSpeakers();toast("Listen for three clicks on every phone.");}
            if(i==2)placement(active);
            if(i==3){if(s.controller!=null&&!s.controller.isEmpty()){active.handoff(null);toast("You control playback again.");}
                else chooseController(active,phones);}
        }).setNegativeButton("Close",null).show();
    }
    private void chooseController(Room active,List<Room.Member> phones) {
        if(phones.isEmpty()){toast("A listener must join first.");return;}
        String[] names=phones.stream().map(m->m.name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Hand off playback controls")
            .setItems(names,(d,i)->{if(room==active&&active.handoff(phones.get(i).id)){
                waitForPhones=false;toast("Controls handed off. Keep this phone’s hotspot on.");
            }else toast("That listener is no longer connected.");}).setNegativeButton("Cancel",null).show();
    }
    private void placement(Room active) {
        if(room!=active)return;
        List<Room.Member> phones=active.listeners();
        String[] names=new String[phones.size()+1];names[0]="Check this phone";
        for(int i=0;i<phones.size();i++)names[i+1]="Check "+phones.get(i).name;
        new AlertDialog.Builder(this).setTitle("Place your speakers")
            .setMessage("Space phones around the listening area, speakers facing up. Check each phone, then run Test sync with everyone.")
            .setPositiveButton("Choose a phone",(d,w)->new AlertDialog.Builder(this).setTitle("Play clicks on one phone")
                .setItems(names,(x,i)->{if(room==active)active.testSpeakers(i==0?"host":phones.get(i-1).id);})
                .setNegativeButton("Cancel",null).show()).setNegativeButton("Close",null).show();
    }
    private void speakerSettings() {
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(22),dp(8),dp(22),0);
        Switch mute=new Switch(this);mute.setText("Mute this phone");mute.setChecked(player.muted());
        mute.setOnCheckedChangeListener((v,on)->player.setMuted(on));box.addView(mute);
        TextView volume=new TextView(this);
        volume.setText("Phone volume · "+Math.round(player.volume()*100)+"%");box.addView(volume);
        SeekBar gain=new SeekBar(this);gain.setMax(100);gain.setProgress(Math.round(player.volume()*100));gain.setContentDescription("Phone volume");box.addView(gain);
        gain.setOnSeekBarChangeListener(slider(n->{player.setVolume(n/100f);volume.setText("Phone volume · "+n+"%");}));
        TextView timing=new TextView(this);timing.setText("Timing adjustment · "+player.timingAdjustment()+" ms");box.addView(timing);
        SeekBar delay=new SeekBar(this);delay.setMax(500);delay.setProgress(player.timingAdjustment()+250);
        delay.setContentDescription("Speaker timing adjustment");box.addView(delay);
        delay.setOnSeekBarChangeListener(slider(n->{player.setTimingAdjustment(n-250);timing.setText("Timing adjustment · "+(n-250)+" ms");}));
        TextView stereo=new TextView(this);stereo.setText("Experimental output balance. Results depend on your phone and speakers.");box.addView(stereo);
        Spinner channel=new Spinner(this);
        ArrayAdapter<String> choices=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Both channels","Left channel","Right channel"});
        channel.setAdapter(choices);channel.setSelection(player.channel().ordinal());box.addView(channel);
        channel.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> a,View v,int position,long id){player.setChannel(Player.Channel.values()[position]);}
            public void onNothingSelected(AdapterView<?> a){}
        });
        new AlertDialog.Builder(this).setTitle("Speaker settings").setView(box)
            .setPositiveButton("Done",null).setNeutralButton("Reset timing",(d,w)->player.setTimingAdjustment(0)).show();
    }
    private SeekBar.OnSeekBarChangeListener slider(java.util.function.IntConsumer change) {
        return new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int n,boolean fromUser){if(fromUser)change.accept(n);}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        };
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
    private void clearRoom() {
        lifecycle++;joining=false;busy=false;misses=0;downloadedTrack=0;hostTrack=0;latest=null;scrubbing=false;
        waitForPhones=false;playAfterLoad=false;importing=false;lastTest=0;connectionHint="";failedTrackHint="";
        joinCode=null;joinAddress=null;retryAfterWifi=false;guestWifi=null;
        ui.removeCallbacks(hostTick);ui.removeCallbacks(guestTick);
        PlaybackService.stop(this);
        if(room!=null){room.close();room=null;}
        Room.Peer old=peer;peer=null;
        if(old!=null)net.execute(()->{try{old.leave();}catch(IOException ignored){}});
        player.cancelTestClicks();player.release();
        for(File f:hostFiles)f.delete();
        for(File f:received.values())f.delete();
        localEntries.clear();hostFiles.clear();received.clear();fetching.clear();transfers.clear();
    }
    @Override public void onBackPressed() {
        switch(screen){
            case "player": case "invite": leaveConfirm();break;
            case "scan":joinScreen();break;
            case "join":lifecycle++;joining=false;retryAfterWifi=false;joinCode=null;joinAddress=null;home();break;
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
        if("join".equals(screen)&&retryAfterWifi&&joinCode!=null){retryAfterWifi=false;join(joinCode,joinAddress);}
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
