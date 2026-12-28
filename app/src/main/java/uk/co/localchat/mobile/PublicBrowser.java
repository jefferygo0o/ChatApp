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
    private int renderAttempts;
    private volatile boolean handoff=false;
    private Button resume;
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
        panel.addView(toolbar);
        resume=new Button(activity);resume.setText("Read page after sign-in");resume.setVisibility(View.GONE);resume.setOnClickListener(v->resumeReading());panel.addView(resume);
        progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);panel.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        page=new WebView(activity);WebSettings s=page.getSettings();
        s.setJavaScriptEnabled(true);s.setDomStorageEnabled(false);s.setAllowFileAccess(false);s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setGeolocationEnabled(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);s.setSafeBrowsingEnabled(true);s.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptCookie(false);CookieManager.getInstance().setAcceptThirdPartyCookies(page,false);
        page.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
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
                if((!handoff&&!"GET".equals(req.getMethod()))||!PublicWebPolicy.shape(u))return true;
                // Allow redirects of current public page; user/model navigation must use the controlled methods.
                return !handoff&&req.isForMainFrame()&&(!awaiting||req.hasGesture());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,String url){return (!handoff&&!awaiting)||!PublicWebPolicy.shape(url);}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req){
                String u=req.getUrl().toString();
                if((!handoff&&!"GET".equals(req.getMethod()))||!PublicWebPolicy.resolvedPublic(u))return blocked();
                return null;
            }
            @Override public void onReceivedSslError(WebView v,SslErrorHandler h,SslError e){h.cancel();if(v==page&&(awaiting||handoff))fail("Secure connection could not be verified.");}
            @Override public void onReceivedHttpError(WebView v,WebResourceRequest r,WebResourceResponse response){
                if(v==page&&r.isForMainFrame()&&awaiting&&response.getStatusCode()>=400)fail("The website returned HTTP "+response.getStatusCode()+".");
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,android.webkit.WebResourceError e){
                if(v==page&&r.isForMainFrame()&&(awaiting||handoff))fail("Page load failed ("+e.getErrorCode()+"): "+e.getDescription());
            }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap favicon){if(v!=page)return;if(PublicWebPolicy.shape(url))address.setText(Uri.parse(url).getHost());if(awaiting){renderAttempts=0;loadStarted=true;status.setText("Loading public page…");}}
            @Override public void onPageFinished(WebView v,String url){
                if(v!=page||!awaiting||!loadStarted||!PublicWebPolicy.shape(url)||!url.equals(v.getUrl()))return;
                final int ticket=navigation;
                status.setText("Reading page…");
                // Fixed, read-only extraction. Never execute model-supplied JavaScript.
                handler.postDelayed(()->extract(ticket,url,false),900);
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
    void start(String requestId,String url,boolean manual){
        if(destroyed||!PublicWebPolicy.shape(url))return;
        if(page!=null){navigation++;awaiting=false;page.stopLoading();container.removeView(panel);page.destroy();page=null;}
        id=requestId;handoff=manual;create();show();
        final int ticket=++navigation;
        events.send("browser_live",id,TextBrowser.host(url));
        address.setText(TextBrowser.host(url));status.setText("Opening page…");
        CookieManager cm=CookieManager.getInstance();
        cm.removeAllCookies(ok->{
            if(destroyed||ticket!=navigation)return;
            cm.setAcceptCookie(manual);
            navigate(url);
            if(manual)pauseForUser();
        });
    }
    private void pauseForUser(){
        handoff=true;awaiting=false;
        if(deadline!=null)handler.removeCallbacks(deadline);
        CookieManager.getInstance().setAcceptCookie(true);
        status.setText("Your turn · check the domain");
        resume.setVisibility(View.VISIBLE);
        events.send("browser_handoff",id,"");
        show();
    }
    private void resumeReading(){
        if(!handoff||page==null||!PublicWebPolicy.shape(page.getUrl()))return;
        if(page.getProgress()<100){status.setText("Wait for the page to finish loading");return;}
        final String url=page.getUrl();final int ticket=navigation;
        new android.app.AlertDialog.Builder(activity).setTitle("Share visible page text?")
            .setMessage("Send visible text from "+TextBrowser.host(url)+" to local Qwen for this answer. Check the page for private information first. Form fields are excluded.")
            .setNegativeButton("Cancel",null).setPositiveButton("Read page",(dialog,which)->{
                if(destroyed||ticket!=navigation||!url.equals(page.getUrl()))return;
                handoff=false;awaiting=true;resume.setVisibility(View.GONE);
                deadline=()->{if(awaiting&&ticket==navigation)fail("Could not read this page.");};handler.postDelayed(deadline,12000);
                extract(ticket,url,true);
            }).show();
    }
    private void navigate(String url){
        if(deadline!=null)handler.removeCallbacks(deadline);
        final int ticket=++navigation;awaiting=true;loadStarted=false;
        deadline=()->{if(awaiting&&ticket==navigation)fail("Page timed out.");};handler.postDelayed(deadline,25000);
        worker.execute(()->{boolean allowed=PublicWebPolicy.resolvedPublic(url);handler.post(()->{
            if(destroyed||ticket!=navigation)return;
            if(!allowed){handoff=false;fail("Could not resolve a public HTTPS address for this site.");return;}
            page.loadUrl(url);
        });});
    }
    private void extract(int ticket,String url,boolean userShared){
        if(destroyed||!awaiting||ticket!=navigation||!url.equals(page.getUrl())||handoff)return;
        String script="(()=>{const shown=e=>e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden';if([...document.querySelectorAll('input[type=password],input[autocomplete=one-time-code],input[autocomplete=current-password]')].some(shown)||/^(sign in|log in|login|verify you are human)/i.test(document.title))return JSON.stringify({wall:true});if(/^(just a moment|access denied|attention required|checking your browser|403 forbidden|404 not found)/i.test(document.title))return JSON.stringify({blocked:true});const all=s=>Array.from(document.querySelectorAll(s)),meta=s=>document.querySelector(s)?.content?.trim()||'',h=all('h1').filter(shown),imgs=all('img'),audit={description:meta('meta[name=description]').slice(0,260),canonical:(document.querySelector('link[rel~=canonical]')?.href||'').split(/[?#]/)[0].slice(0,220),viewport:meta('meta[name=viewport]').slice(0,100),robots:meta('meta[name=robots]').slice(0,100),lang:document.documentElement.lang.slice(0,32),h1:h.length,heading:(h[0]?.innerText||'').slice(0,150),h2:all('h2').filter(shown).length,images:imgs.length,missing:imgs.filter(i=>!i.hasAttribute('alt')).length,links:all('a[href]').filter(a=>a.protocol==='https:'&&a.origin===location.origin).length,schema:all('script[type]').filter(s=>s.type.toLowerCase()==='application/ld+json').length,width:innerWidth,overflow:Math.max(0,document.documentElement.scrollWidth-innerWidth)};const w=innerWidth,items=[...document.querySelectorAll('h1,h2,button,a,img')].filter(e=>shown(e)&&!e.closest('form,[contenteditable],[hidden],[aria-hidden=true]')).slice(0,40);const layout=items.slice(0,14).map(e=>{let b=e.getBoundingClientRect();return [e.tagName,(e.innerText||e.alt||'').slice(0,35),...[b.x,b.y,b.width,b.height].map(Math.round)]});const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);let t='',n,limit=3000;while((n=walker.nextNode())&&limit-->0&&t.length<2300){const p=n.parentElement;if(p&&!p.closest('form,input,textarea,select,script,style,noscript,[contenteditable],[hidden],[aria-hidden=true]')&&shown(p)&&n.textContent.trim())t+=' '+n.textContent.trim().slice(0,600)}return JSON.stringify({audit,readable:t.trim().length,title:document.title.slice(0,140),text:'Viewport '+w+'x'+innerHeight+'; horizontal overflow '+(document.documentElement.scrollWidth>w)+'; [tag,label,x,y,width,height] '+JSON.stringify(layout)+'; text '+t})})()";
        page.evaluateJavascript(script,raw->{
            if(destroyed||!awaiting||ticket!=navigation||!url.equals(page.getUrl()))return;
            try{
                JSONObject data=new JSONObject(new JSONArray("["+raw+"]").getString(0));
                if(data.optBoolean("wall")){
                    boolean first=!userShared&&!handoff;pauseForUser();
                    if(first)page.reload();return;
                }
                if(data.optBoolean("blocked")){fail("The site showed an access check or error page.");return;}
                if(!userShared&&data.optInt("readable")<70&&renderAttempts++<4){
                    handler.postDelayed(()->extract(ticket,url,false),900);return;
                }
                if(!userShared&&data.optInt("readable")==0){fail("The page opened but returned no readable text after rendering.");return;}
                if(userShared)data.remove("audit");
                if(!userShared){
                    android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(144,96,android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas canvas=new android.graphics.Canvas(b);
                    float scale=144f/Math.max(1,page.getWidth());canvas.scale(scale,scale);page.draw(canvas);
                    java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();b.compress(android.graphics.Bitmap.CompressFormat.JPEG,72,out);b.recycle();
                    events.send("browser_thumb",id,android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP));
                }
                data.put("url",userShared?"https://"+TextBrowser.host(url)+"/":TextBrowser.clean(url)).put("private",userShared);
                complete("browser_pages",new JSONArray().put(data).toString(),"Page read");
                if(userShared){hide();page.stopLoading();container.removeView(panel);page.destroy();page=null;panel=null;CookieManager.getInstance().removeAllCookies(null);CookieManager.getInstance().setAcceptCookie(false);}
            }catch(Exception e){fail("Could not read the page.");}
        });
    }
    private void complete(String kind,String content,String message){
        awaiting=false;if(deadline!=null)handler.removeCallbacks(deadline);status.setText(message);events.send(kind,id,content);
    }
    private void fail(String message){
        awaiting=false;handoff=false;if(page==null)return;
        complete("browser_error",message,message);cancel(id);
    }
    void cancel(String requestId){if(!id.equals(requestId)||page==null)return;navigation++;awaiting=false;handoff=false;hide();CookieManager.getInstance().removeAllCookies(null);CookieManager.getInstance().setAcceptCookie(false);if(deadline!=null)handler.removeCallbacks(deadline);page.stopLoading();container.removeView(panel);page.destroy();page=null;panel=null;}
    void destroy(){CookieManager.getInstance().removeAllCookies(null);destroyed=true;navigation++;handler.removeCallbacksAndMessages(null);if(page!=null){page.stopLoading();container.removeView(panel);page.destroy();page=null;}}
}
