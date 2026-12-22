package local.haru.book;
import android.app.*;
import android.webkit.*;
import android.content.*;
import android.net.Uri;
import java.io.*;
public class Main extends Activity {
 WebView w; ValueCallback<Uri[]> callback; StringBuilder data;
 public void onCreate(android.os.Bundle b){
 super.onCreate(b);
 getWindow().addFlags(8192);
 getWindow().setStatusBarColor(0xff215b49);
 w=new WebView(this);setContentView(w);
 WebSettings s=w.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);s.setAllowFileAccess(false);
 w.setWebViewClient(new WebViewClient(){public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}});
 w.setWebChromeClient(new WebChromeClient(){
 public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> cb,FileChooserParams p){
 callback=cb;Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(p.getAcceptTypes()[0].startsWith("image")?"image/*":"*/*");startActivityForResult(i,1);return true;}});
 w.addJavascriptInterface(new Bridge(),"Haru");w.loadUrl("file:///android_asset/Haru.html");
 }
 public class Bridge{
 @JavascriptInterface public void exit(){runOnUiThread(()->moveTaskToBack(true));}
 @JavascriptInterface public void begin(){data=new StringBuilder();}
 @JavascriptInterface public void chunk(String s){data.append(s);}
 @JavascriptInterface public void write(String name){runOnUiThread(()->startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE,name),2));}
 }
 public void onBackPressed(){w.evaluateJavascript("back()",null);}
 protected void onActivityResult(int request,int result,Intent i){
 Uri u=result==RESULT_OK&&i!=null?i.getData():null;
 w.evaluateJavascript("picking=false",null);
 if(request==1&&callback!=null){callback.onReceiveValue(u==null?null:new Uri[]{u});callback=null;}
 if(request==2&&u!=null&&data!=null){StringBuilder snapshot=data;data=null;new Thread(()->{
 try(OutputStream out=getContentResolver().openOutputStream(u,"wt")){out.write(snapshot.toString().getBytes("UTF-8"));}
 catch(Exception e){w.post(()->w.evaluateJavascript("say('백업 실패')",null));return;}
 w.post(()->w.evaluateJavascript("say('백업 저장 완료')",null));}).start();}
 }
}
