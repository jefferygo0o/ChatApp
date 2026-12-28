package uk.co.localchat.mobile;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;
import org.json.JSONObject;

/** Separate Chromium renderer with no application JavaScript interface or personal Chrome session. */
final class PublicBrowser {
    interface Events { void send(String kind,String id,String content); }
    private final Activity activity;
    private final LinearLayout container;
    private final ExecutorService worker;
    private final Events events;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LinearLayout panel;
    private WebView page;
    private TextView address, status;
    private ProgressBar progress;
    private Runnable deadline;
    private String id="", phase="search", expected="";
    private boolean loadStarted=false;
    private JSONArray links=new JSONArray();
    private int navigation=0;
    private boolean awaiting=false, destroyed=false;
    private boolean shown=false;

    PublicBrowser(Activity activity,LinearLayout container,ExecutorService worker,Events events){
        this.activity=activity; this.container=container; this.worker=worker; this.events=events;
    }
    private int dp(int n){return (int)(n*activity.getResources().getDisplayMetrics().density+0.5);}
    private void create(){
        if(page!=null)return;
        panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(Color.rgb(249,248,244));
        LinearLayout toolbar=new LinearLayout(activity);toolbar.setOrientation(LinearLayout.HORIZONTAL);toolbar.setPadding(dp(12),dp(4),dp(4),dp(4));
        LinearLayout labels=new LinearLayout(activity);labels.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(activity);status.setTextColor(Color.rgb(35,123,96));status.setTextSize(12);status.setText("Live browser");
        address=new TextView(activity);address.setSingleLine(true);address.setTextSize(12);address.setTextColor(Color.DKGRAY);address.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(status);labels.addView(address);toolbar.addView(labels,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        Button hide=new Button(activity);hide.setText("Hide");hide.setContentDescription("Hide live browser");hide.setOnClickListener(v->hide());toolbar.addView(hide,new LinearLayout.LayoutParams(dp(76),dp(48)));
        panel.addView(toolbar);progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);panel.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        page=new WebView(activity);WebSettings s=page.getSettings();
        s.setJavaScriptEnabled(true);s.setDomStorageEnabled(false);s.setAllowFileAccess(false);s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setGeolocationEnabled(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);s.setSafeBrowsingEnabled(true);s.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptCookie(false);CookieManager.getInstance().setAcceptThirdPartyCookies(page,false);
        page.setDownloadListener((u,agent,disposition,mime,len)->status.setText("Downloads are disabled"));
        page.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView view,int value){progress.setProgress(value);progress.setVisibility(value==100?View.INVISIBLE:View.VISIBLE);}
            @Override public void onPermissionRequest(PermissionRequest request){request.deny();}
            @Override public boolean onShowFileChooser(WebView v,android.webkit.ValueCallback<Uri[]> cb,FileChooserParams params){cb.onReceiveValue(null);return true;}
            @Override public void onGeolocationPermissionsShowPrompt(String origin,android.webkit.GeolocationPermissions.Callback cb){cb.invoke(origin,false,false);}
        });
        page.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){
                // Prevent automatic/manual POST, unsupported schemes and unapproved top-level navigations.
                String u=req.getUrl().toString();
                if(!"GET".equals(req.getMethod())||!PublicWebPolicy.shape(u))return true;
                // Allow redirects of current public page; user/model navigation must use the controlled methods.
                return req.isForMainFrame()&&(!awaiting||req.hasGesture());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,String url){return !awaiting||!PublicWebPolicy.shape(url);}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req){
                String u=req.getUrl().toString();
                if(!"GET".equals(req.getMethod())||!PublicWebPolicy.resolvedPublic(u))return blocked();
                return null;
            }
            @Override public void onReceivedSslError(WebView v,SslErrorHandler h,SslError e){h.cancel();if(awaiting)fail("Secure connection could not be verified.");}
            @Override public void onReceivedError(WebView v,WebResourceRequest r,android.webkit.WebResourceError e){if(r.isForMainFrame()&&awaiting)fail("The page could not be loaded.");}
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap favicon){if(awaiting){loadStarted=true;address.setText(url);status.setText("Loading public page…");}}
            @Override public void onPageFinished(WebView v,String url){
                if(!awaiting||!loadStarted||!PublicWebPolicy.shape(url)||!url.equals(v.getUrl()))return;
                final int ticket=navigation;
                status.setText("Reading page…");
                // Fixed, read-only extraction. Never execute model-supplied JavaScript.
                handler.postDelayed(()->extract(ticket,url),700);
            }
        });
        panel.addView(page,new LinearLayout.LayoutParams(-1,0,1));
        int height=Math.max(dp(200),Math.min(dp(340),(int)(activity.getResources().getDisplayMetrics().heightPixels*.43)));
        container.addView(panel,0,new LinearLayout.LayoutParams(-1,height));show();
    }
    private static WebResourceResponse blocked(){return new WebResourceResponse("text/plain","UTF-8",403,"Blocked",java.util.Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    void show(){if(panel!=null){panel.setVisibility(View.VISIBLE);shown=true;events.send("browser_visibility",id,"shown");}}
    void hide(){if(panel!=null){panel.setVisibility(View.GONE);shown=false;events.send("browser_visibility",id,"hidden");}}
    boolean isShown(){return shown;}
    void start(String requestId,String query){
        if(destroyed)return;
        id=requestId;create();show();links=new JSONArray();String q=query.trim();
        try{android.view.inputmethod.InputMethodManager imm=(android.view.inputmethod.InputMethodManager)activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);if(imm!=null&&activity.getCurrentFocus()!=null)imm.hideSoftInputFromWindow(activity.getCurrentFocus().getWindowToken(),0);}catch(Exception ignored){}
        java.util.regex.Matcher matcher=java.util.regex.Pattern.compile("https://[^\\s<>]+").matcher(q);
        String direct=matcher.find()?matcher.group().replaceAll("[.,;!)]$",""):null;
        phase=direct!=null?"page":"search";
        navigate(direct!=null?direct:"https://html.duckduckgo.com/html/?q="+Uri.encode(q.substring(0,Math.min(500,q.length()))));
    }
    void follow(String requestId,int index){
        if(!id.equals(requestId)||awaiting)return;
        JSONObject link=links.optJSONObject(index);
        if(link==null){fail("No matching link was found.");return;}
        phase="page";show();navigate(link.optString("url"));
    }
    private void navigate(String url){
        if(deadline!=null)handler.removeCallbacks(deadline);
        awaiting=false;page.stopLoading();final int ticket=++navigation;expected=url;awaiting=true;loadStarted=false;
        address.setText(url);status.setText("Checking destination…");
        deadline=()->{if(awaiting&&ticket==navigation)fail("The page timed out.");};handler.postDelayed(deadline,25000);
        worker.execute(()->{boolean allowed=PublicWebPolicy.resolvedPublic(url);handler.post(()->{if(destroyed||ticket!=navigation||!awaiting)return;if(!allowed){fail("Only public HTTPS destinations are allowed.");return;}page.loadUrl(url);});});
    }
    private static String unwrap(String raw){
        try{
            Uri u=Uri.parse(raw);
            String host=u.getHost();
            if((host!=null&&(host.equals("duckduckgo.com")||host.endsWith(".duckduckgo.com")))&&u.getPath()!=null&&u.getPath().startsWith("/l/")){
                String target=u.getQueryParameter("uddg");if(target!=null)return target;
            }
        }catch(Exception ignored){}
        return raw;
    }
    private void extract(int ticket,String url){
        if(destroyed||!awaiting||ticket!=navigation||!url.equals(page.getUrl()))return;
        String script="(()=>{const body=document.body;const a=[...document.querySelectorAll('a.result__a,a[href]')];return JSON.stringify({title:document.title||'',text:(body?body.innerText:'').slice(0,5000),links:a.slice(0,100).map(x=>({label:(x.innerText||x.getAttribute('aria-label')||'').trim().slice(0,160),url:x.href}))})})()";
        page.evaluateJavascript(script,raw->{
            if(destroyed||!awaiting||ticket!=navigation)return;
            try{
                String json=new JSONArray("["+raw+"]").getString(0);JSONObject data=new JSONObject(json);
                JSONArray all=data.optJSONArray("links"),safe=new JSONArray();java.util.HashSet<String> seen=new java.util.HashSet<>();
                if(all!=null)for(int i=0;i<all.length()&&safe.length()<12;i++){
                    JSONObject item=all.optJSONObject(i);if(item==null)continue;
                    String u=unwrap(item.optString("url")),label=item.optString("label").trim();
                    if(label.length()<3||!PublicWebPolicy.shape(u)||!seen.add(u))continue;
                    if("search".equals(phase)&&(u.contains("duckduckgo.com/")||u.contains("duckduckgo.com?")))continue;
                    safe.put(new JSONObject().put("label",label).put("url",u));
                }
                links=safe;
                JSONObject result=new JSONObject().put("phase",phase).put("url",url).put("title",data.optString("title")).put("text",data.optString("text")).put("links",safe);
                complete("browser_result",result.toString(),"Page read");
            }catch(Exception e){fail("Could not read the page.");}
        });
    }
    private void complete(String kind,String content,String message){
        awaiting=false;if(deadline!=null)handler.removeCallbacks(deadline);status.setText(message);events.send(kind,id,content);
    }
    private void fail(String message){if(page!=null)page.stopLoading();complete("browser_error",message,message);}
    void cancel(String requestId){if(!id.equals(requestId))return;navigation++;awaiting=false;if(deadline!=null)handler.removeCallbacks(deadline);if(page!=null)page.stopLoading();status.setText("Browser stopped");}
    void destroy(){destroyed=true;navigation++;handler.removeCallbacksAndMessages(null);if(page!=null){page.stopLoading();container.removeView(panel);page.destroy();page=null;}}
}
