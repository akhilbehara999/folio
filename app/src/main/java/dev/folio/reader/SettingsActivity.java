package dev.folio.reader;

import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import dev.folio.reader.FolioIcon.Kind;

public final class SettingsActivity extends StudioActivity {
    static final String PORTFOLIO="https://akhil-portfolio-rho.vercel.app/";
    private SharedPreferences prefs;
    private boolean privacy;
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("library",MODE_PRIVATE);
        display();
        if(state!=null&&state.getBoolean("policy"))policy();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);out.putBoolean("policy",privacy);
    }
    private void display(){
        privacy=false;
        int theme=prefs.getInt("theme",2);
        light=theme==1||(theme==3&&(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_NO);
        surface=light?0xffeff3fc:0xff000000;
        ink=light?0xff14203c:0xfff4f6fc;
        muted=light?0xff53617a:0xffa6b1c6;
        card=light?0xffffffff:0xff151922;
        accent=light?0xff2854ba:0xff99baff;
        scroll.setBackgroundColor(surface);
        getWindow().getDecorView().setSystemUiVisibility(light?View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR:0);
        top("Settings",Kind.SETTINGS,accent,this::finish);
        text("Theme",17,ink,true);
        choices(new String[]{"AMOLED","Light","System"},theme==1?1:theme==3?2:0,i->{
            prefs.edit().putInt("theme",new int[]{2,1,3}[i]).apply();display();
        });
        text("Reading & playback",17,ink,true);
        toggle("Keep screen on while reading","keep_awake",false);
        toggle("Resume videos","resume_video",true);
        toggle("Play next in queue","play_next",true);
        text("Privacy & about",17,ink,true);
        button("Manage device permissions",()->open(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))),false);
        button("Privacy policy",this::policy,false);
        button("Akhil Behara  ↗  Portfolio",()->open(new Intent(Intent.ACTION_VIEW,Uri.parse(PORTFOLIO))),false);
        text("folio v1  ·  Build 19",13,muted,false).setGravity(Gravity.CENTER);
    }
    private void toggle(String title,String key,boolean def){
        int style=light?androidx.appcompat.R.style.Theme_AppCompat_Light_NoActionBar:androidx.appcompat.R.style.Theme_AppCompat_NoActionBar;
        var sw=new androidx.appcompat.widget.SwitchCompat(new ContextThemeWrapper(this,style));
        sw.setTypeface(getResources().getFont(R.font.manrope));
        sw.setText(title);sw.setTextColor(ink);sw.setTextSize(15);
        sw.setBackground(round(card,18));sw.setPadding(dp(15),dp(14),dp(14),dp(14));
        sw.setMinHeight(dp(56));sw.setSwitchPadding(dp(12));
        sw.setChecked(prefs.getBoolean(key,def));
        sw.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean(key,on).apply());
        add(sw,-2);
    }
    private void open(Intent intent){
        try{startActivity(intent);}catch(ActivityNotFoundException|SecurityException e){toast("No app could open this link");}
    }
    private void policy(){
        privacy=true;top("Privacy policy",Kind.SHIELD,accent,this::display);
        section("Your device","folio works without an account. It has no internet permission and does not upload your library or send usage analytics.");
        section("Media access","Music and Videos request permission to list files indexed by Android and show artwork or thumbnails. Android may allow access to selected videos only. Change access in device settings. You can also open individual files with the system picker.");
        section("Local data","folio stores regular notes, preferences, recent file names, file references, reading progress and playback positions on this device. Recent items may remain after you revoke access. Background playback can show artwork and titles on your lock screen.");
        section("Private copies","Private files are encrypted using Android Keystore protection. Exporting creates a readable copy outside the vault. Clearing app data or uninstalling may permanently remove notes, keys and private files.");
        section("Other apps and services","Sharing or exporting passes the selected content to your chosen app or provider. Cloud storage, document scanning, downloaded language models, speech engines and external links use their providers’ own privacy practices.");
        button("Akhil Behara  ↗  Portfolio",()->open(new Intent(Intent.ACTION_VIEW,Uri.parse(PORTFOLIO))),false);
    }
    private void section(String name,String details){
        text(name,17,ink,true);text(details,15,muted,false).setLineSpacing(dp(4),1);
    }
    @Override public void onBackPressed(){if(privacy)display();else super.onBackPressed();}
}
