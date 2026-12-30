package dev.folio.reader;

import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import javax.crypto.KeyGenerator;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=35)
public class VaultFlowTest {
    public static class TestScreen extends VaultActivity {
        @Override VaultStore openStore(File dir)throws Exception {
            // Substitute only the hardware-backed key unavailable on the host.
            return new VaultStore(dir,KeyGenerator.getInstance("AES").generateKey());
        }
    }
    private View root;
    private View find(View node,String name,List<EditText> inputs){
        if(node instanceof EditText input)inputs.add(input);
        if(node instanceof TextView label && name.contentEquals(label.getText()))return node;
        if(node instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),name,inputs);
            if(child!=null)return child;
        }
        return null;
    }
    private void click(String action,String... data)throws Exception{
        for(int i=0;i<1000;i++){
            shadowOf(Looper.getMainLooper()).idle();
            List<EditText> inputs=new ArrayList<>();
            View button=find(root,action,inputs);
            if(button!=null){
                for(int j=0;j<data.length;j++)inputs.get(j).setText(data[j]);
                button.performClick();
                return;
            }
            Thread.sleep(15);
        }
        fail("Missing action "+action);
    }
    @Test public void setupRecoverLock()throws Exception{
        try(var c=Robolectric.buildActivity(TestScreen.class).setup()){
            root=c.get().getWindow().getDecorView();
            assertTrue((c.get().getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0);
            click("Continue","initial-pass","initial-pass");
            click("Set up private copies","Where was it?","The Skylight","the skylight");
            click("Forgot password?");
            click("Verify answer","THE SKYLIGHT");
            click("Save password","changed-pass","changed-pass");
            click("Unlock","changed-pass");
            click("Lock now");
            assertNotNull(find(root,"Forgot password?",new ArrayList<>()));
        }
    }
}
