package com.papyper.homedesk;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The developer console's Network tab for one page (tab). Records only while the Network tab has been opened in
 * the console window (until that window closes). Three sources, merged into one row per request:
 * <ul>
 * <li>WebViewClient.shouldInterceptRequest / onReceivedHttpError / onReceivedError: every request of the page and
 * its frames (URL, method, request headers WebView shows; status only for errors);</li>
 * <li>the page's Performance resource timing (top frame, polled): type, status, duration, sizes;</li>
 * <li>"Bodies" (per tab, off by default): a script in every frame wraps fetch / XMLHttpRequest / WebSocket for
 * request + response headers and bodies and WebSocket messages. It sends nothing while not recording.</li>
 * </ul>
 * Not seen: requests made by service workers.
 */
final class NetLog {

    private static final String NAME = "HomeDeskNet";
    private static final Set<String> ANY_ORIGIN = Collections.singleton("*");
    private static final int MAX_ENTRIES = 1000, MAX_FRAMES = 500, MAX_PROXIES = 50;
    private static final String[] TYPES = {"All", "Fetch/XHR", "Doc", "JS", "CSS", "Img", "Media", "WS", "Other"};
    private static final int T_ALL = 0, T_XHR = 1, T_DOC = 2, T_JS = 3, T_CSS = 4, T_IMG = 5, T_MEDIA = 6, T_WS = 7,
            T_OTHER = 8;

    private static final String SCRIPT = """
            (function(){
            if(window.__hdNet)return;window.__hdNet=1;
            var B=window.HomeDeskNet;if(!B)return;
            var on=__ON__,P=Math.random().toString(36).slice(2,8),N=0,MAX=100000;
            B.addEventListener('message',function(e){on=e.data==='1'});
            try{B.postMessage('{"k":"hello"}')}catch(e){}
            function send(o){if(on)try{B.postMessage(JSON.stringify(o))}catch(e){}}
            function abs(u){try{return new URL(u,location.href).href}catch(e){return String(u)}}
            function cut(s){return s.length>MAX?s.slice(0,MAX):s}
            function text(ct){return !ct||/^text\\/|json|xml|javascript|x-www-form-urlencoded|graphql/i.test(ct)}
            function body(o,b){if(b==null)return;
             if(typeof b==='string'){o.b=cut(b);return}
             if(b instanceof URLSearchParams){o.b=cut(b.toString());return}
             if(typeof FormData!=='undefined'&&b instanceof FormData){var a=[];b.forEach(function(v,k){a.push(k+'='+(typeof v==='string'?v:'(file '+(v.name||'')+', '+v.size+' bytes)'))});o.bn='(form data) '+cut(a.join('&'));return}
             if(b instanceof Blob){o.bn='(binary, '+b.size+' bytes)';return}
             if(b instanceof ArrayBuffer||ArrayBuffer.isView(b)){o.bn='(binary, '+b.byteLength+' bytes)';return}
             if(typeof Document!=='undefined'&&b instanceof Document){o.bn='(document)';return}
             o.bn='(stream)'}
            function hdrs(h){var o={};try{if(h)new Headers(h).forEach(function(v,k){o[k]=v})}catch(e){}return o}
            function ph(s){var o={};(s||'').trim().split(/[\\r\\n]+/).forEach(function(l){var i=l.indexOf(':');if(i>0)o[l.slice(0,i).trim()]=l.slice(i+1).trim()});return o}
            function fr(x){return typeof x==='string'?(x.length>2000?x.slice(0,2000)+'…':x):'(binary, '+(x&&x.byteLength!=null?x.byteLength:x&&x.size)+' bytes)'}
            function read(r,id,t0){try{
             var ct=r.headers.get('content-type')||'';
             if(r.type==='opaque'){send({k:'body',id:id,bn:'(opaque no-cors response: not readable)'});return}
             if(/event-stream/i.test(ct)){send({k:'body',id:id,bn:'(event stream)'});return}
             if(!text(ct)){send({k:'body',id:id,bn:'(not shown: '+ct+')'});return}
             var rd=r.clone().body;rd=rd&&rd.getReader();if(!rd)return;
             var dec=new TextDecoder(),s='',len=0;
             var done=function(c){send({k:'body',id:id,b:s.slice(0,MAX),bl:len,cut:c?1:0,d:Date.now()-t0})};
             (function pump(){rd.read().then(function(x){
               if(x.done){s+=dec.decode();done(false);return}
               len+=x.value.byteLength;s+=dec.decode(x.value,{stream:true});
               if(s.length>=MAX){done(true);try{rd.cancel()}catch(e){}return}
               pump()},function(e){send({k:'body',id:id,bn:'(body not read: '+(e&&e.message||e)+')'})})})();
            }catch(e){}}
            var F=window.fetch;
            if(F)window.fetch=function(input,init){
             if(!on)return F.apply(this,arguments);
             var id=P+'-'+(++N),t0=Date.now();
             try{var o={k:'req',id:id,t:'fetch',m:'GET',h:{},s:t0};
              if(typeof Request!=='undefined'&&input instanceof Request){o.u=input.url;o.m=input.method;o.h=hdrs(input.headers)}else o.u=abs(input);
              if(init){if(init.method)o.m=String(init.method).toUpperCase();if(init.headers)o.h=hdrs(init.headers);if('body' in init)body(o,init.body)}
              send(o)}catch(e){}
             var p=F.apply(this,arguments);
             p.then(function(r){try{send({k:'res',id:id,st:r.status,sx:r.statusText,h:hdrs(r.headers),d:Date.now()-t0});read(r,id,t0)}catch(e){}},
               function(e){send({k:'err',id:id,e:String(e&&e.message||e),d:Date.now()-t0})});
             return p};
            var X=window.XMLHttpRequest&&XMLHttpRequest.prototype;
            if(X){var O=X.open,S=X.send,SH=X.setRequestHeader;
             X.open=function(m,u){try{this.__hd={id:P+'-'+(++N),m:String(m).toUpperCase(),u:abs(u),h:{}}}catch(e){}return O.apply(this,arguments)};
             X.setRequestHeader=function(k,v){try{if(this.__hd)this.__hd.h[k]=v}catch(e){}return SH.apply(this,arguments)};
             X.send=function(b){var x=this,d=x.__hd;
              if(on&&d)try{d.s=Date.now();var o={k:'req',id:d.id,t:'xhr',m:d.m,u:d.u,h:d.h,s:d.s};body(o,b);send(o);
               x.addEventListener('loadend',function(){try{
                var t=Date.now()-d.s;
                if(x.status===0){send({k:'err',id:d.id,e:'failed (status 0)',d:t});return}
                var r={k:'res',id:d.id,st:x.status,sx:x.statusText,h:ph(x.getAllResponseHeaders()),d:t},rt=x.responseType;
                if(rt===''||rt==='text'){var s=x.responseText||'';r.bl=s.length;r.b=cut(s);r.cut=s.length>MAX?1:0}
                else if(rt==='json'){try{r.b=cut(JSON.stringify(x.response))}catch(e){}}
                else r.bn='('+rt+' response)';
                send(r)}catch(e){}})}catch(e){}
              return S.apply(this,arguments)}}
            var W=window.WebSocket;
            if(W){class H extends W{constructor(u,p){super(...arguments);try{if(!on)return;
              var ws=this,id=P+'-'+(++N),t0=Date.now();this.__hd=id;
              send({k:'req',id:id,t:'ws',m:'GET',u:this.url,h:{},s:t0});
              this.addEventListener('open',function(){send({k:'res',id:id,st:101,sx:'Switching Protocols',h:{'sec-websocket-protocol':ws.protocol||''},d:Date.now()-t0})});
              this.addEventListener('message',function(e){send({k:'frame',id:id,o:0,d:fr(e.data),s:Date.now()})});
              this.addEventListener('error',function(){send({k:'err',id:id,e:'WebSocket error'})});
              this.addEventListener('close',function(e){send({k:'close',id:id,c:e.code,r:e.reason||''})})}catch(e){}}
              send(x){try{if(this.__hd)send({k:'frame',id:this.__hd,o:1,d:fr(x),s:Date.now()})}catch(e){}return super.send(x)}}
             try{Object.defineProperty(H,'name',{value:'WebSocket'})}catch(e){}
             window.WebSocket=H}
            })();
            """;

    /** Performance timing since the last poll: page origin time + index of the next resource entry. */
    private static final String POLL = """
            (function(o,n){try{var p=performance,t=p.timeOrigin,out=[];
             if(!p.__hdBuf){p.__hdBuf=1;try{p.setResourceTimingBufferSize(5000)}catch(e){}}
             var f=function(e){return [e.name,e.initiatorType||'navigation',t+e.startTime,e.duration,e.transferSize||0,
               e.encodedBodySize||0,e.decodedBodySize||0,e.responseStatus||0,e.nextHopProtocol||'']};
             var r=p.getEntriesByType('resource');
             if(o<0)return JSON.stringify({o:t,n:r.length,e:[]});
             if(t!==o){n=0;var v=p.getEntriesByType('navigation')[0];if(v)out.push(f(v))}
             for(var i=n;i<r.length;i++)out.push(f(r[i]));
             return JSON.stringify({o:t,n:r.length,e:out})}catch(x){return null}})
            """;

    private static final class Frame {
        final boolean out;
        final long time;
        final String data;

        Frame(boolean out, long time, String data) {
            this.out = out;
            this.time = time;
            this.data = data;
        }
    }

    private static final class Entry {
        String url, key, method = "GET";
        long start;                             // ms since epoch
        boolean seenNative, mainFrame;
        Map<String, String> reqHeaders;         // as WebView shows them (no cookies)
        String hookType;                        // fetch / xhr / ws: seen by the page script
        Map<String, String> hookReqHeaders;     // what the page set
        String reqBody, reqBodyNote;
        int status;
        String statusText;
        Map<String, String> resHeaders;
        String resBody, resBodyNote;
        long resBodyLen = -1;
        boolean resBodyCut;
        String error;
        boolean perf;
        String initiator, protocol;
        double duration = -1;                   // ms
        long transfer, encoded, decoded;
        List<Frame> frames;
        int frameCount;
        String closed;
        int version;

        Entry(String url, String method, long start) {
            this.url = url;
            this.key = key(url);
            if (method != null)
                this.method = method;
            this.start = start;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, Entry> byHookId = new LinkedHashMap<>(256, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, NetLog.Entry> eldest) {
            return size() > 2 * MAX_ENTRIES;
        }
    };
    private volatile boolean recording;
    private boolean hook;                       // "Bodies" is on for this tab
    private WebView hookedOn;
    private ScriptHandler hookScript;
    private final List<JavaScriptReplyProxy> proxies = new ArrayList<>();
    private WebView web;                        // the tab's current WebView
    private Function<String, String> cookies;   // URL -> Cookie header of the tab's profile (for Copy as cURL)
    private Supplier<WebView> page;
    private double perfOrigin = -1;
    private int perfIndex;
    private boolean polling, redrawPending;
    private Runnable ui;                        // the open Network tab
    private Entry detailEntry;
    private Runnable detailUi;

    // ---------------- capture ----------------

    /** The tab got a (new) WebView: put the page script back on it if Bodies is on. */
    void attach(WebView web, Function<String, String> cookies) {
        this.web = web;
        this.cookies = cookies;
        hookedOn = null;     // the old WebView is gone (destroyed or about to be)
        hookScript = null;
        proxies.clear();
        perfOrigin = -1;
        if (hook)
            installHook();
    }

    private void installHook() {
        if (web == null || !ClipboardBridge.supported())
            return;
        if (hookedOn != web) {
            hookedOn = web;
            WebViewCompat.addWebMessageListener(web, NAME, ANY_ORIGIN, (view, message, origin, isMainFrame, reply) -> {
                if (message.getData() != null)
                    onHook(message.getData(), reply);
            });
        }
        if (hookScript != null)
            hookScript.remove();
        hookScript = WebViewCompat.addDocumentStartJavaScript(web, SCRIPT.replace("__ON__", recording ? "1" : "0"),
                ANY_ORIGIN);
    }

    private void removeHook() {
        if (hookScript != null) {
            hookScript.remove();
            hookScript = null;
        }
        if (hookedOn != null) {
            try {
                WebViewCompat.removeWebMessageListener(hookedOn, NAME);
            } catch (RuntimeException ignored) {
            }
            hookedOn = null;
        }
        proxies.clear();
    }

    /** Tells pages with the script (now and after reloads) whether to send. */
    private void hookState() {
        if (!hook || hookedOn == null)
            return;
        installHook(); // script for the next pages, with the new state
        for (JavaScriptReplyProxy p : proxies) {
            try {
                p.postMessage(recording ? "1" : "0");
            } catch (RuntimeException ignored) {
            }
        }
    }

    /** WebViewClient.shouldInterceptRequest: any thread. */
    void onRequest(WebResourceRequest r) {
        if (!recording)
            return;
        String url = r.getUrl().toString();
        if (!url.startsWith("http:") && !url.startsWith("https:"))
            return;
        String method = r.getMethod();
        boolean mainFrame = r.isForMainFrame();
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (r.getRequestHeaders() != null)
            headers.putAll(r.getRequestHeaders());
        long now = System.currentTimeMillis();
        main.post(() -> {
            if (!recording)
                return;
            Entry e = match(key(url), method, now, x -> !x.seenNative && x.hookType != null, false);
            if (e == null)
                e = insert(new Entry(url, method, now));
            e.seenNative = true;
            e.mainFrame = mainFrame;
            e.reqHeaders = headers;
            changed(e);
        });
    }

    /** WebViewClient.onReceivedHttpError (main thread). */
    void onHttpError(WebResourceRequest r, WebResourceResponse res) {
        if (!recording)
            return;
        String url = r.getUrl().toString();
        Entry e = match(key(url), r.getMethod(), System.currentTimeMillis(), x -> x.status == 0, false);
        if (e == null)
            e = insert(new Entry(url, r.getMethod(), System.currentTimeMillis()));
        e.status = res.getStatusCode();
        e.statusText = res.getReasonPhrase();
        if (e.resHeaders == null && res.getResponseHeaders() != null)
            e.resHeaders = new TreeMap<>(res.getResponseHeaders());
        changed(e);
    }

    /** WebViewClient.onReceivedError (main thread): DNS, connection, TLS, blocked ... */
    void onError(WebResourceRequest r, WebResourceError error) {
        if (!recording)
            return;
        String url = r.getUrl().toString();
        Entry e = match(key(url), r.getMethod(), System.currentTimeMillis(), x -> x.status == 0 && x.error == null,
                false);
        if (e == null)
            e = insert(new Entry(url, r.getMethod(), System.currentTimeMillis()));
        e.error = String.valueOf(error.getDescription());
        changed(e);
    }

    private void onHook(String data, JavaScriptReplyProxy reply) {
        JSONObject m;
        try {
            m = new JSONObject(data);
        } catch (JSONException e) {
            return;
        }
        String k = m.optString("k");
        if (k.equals("hello")) {
            proxies.add(reply);
            while (proxies.size() > MAX_PROXIES)
                proxies.remove(0);
            reply.postMessage(recording ? "1" : "0");
            return;
        }
        if (!recording)
            return;
        String id = m.optString("id");
        Entry e;
        if (k.equals("req")) {
            String url = m.optString("u"), method = m.optString("m", "GET");
            long start = m.optLong("s", System.currentTimeMillis());
            String type = m.optString("t");
            e = type.equals("ws") ? null
                    : match(key(url), method, start, x -> x.hookType == null && x.seenNative, false);
            if (e == null)
                e = insert(new Entry(url, method, start));
            e.hookType = type;
            e.hookReqHeaders = map(m.optJSONObject("h"));
            e.reqBody = m.has("b") ? m.optString("b") : null;
            e.reqBodyNote = m.has("bn") ? m.optString("bn") : null;
            byHookId.put(id, e);
            changed(e);
            return;
        }
        e = byHookId.get(id);
        if (e == null)
            return;
        switch (k) {
            case "res":
                e.status = m.optInt("st");
                e.statusText = m.optString("sx");
                e.resHeaders = map(m.optJSONObject("h"));
                if (m.has("d") && !e.perf)
                    e.duration = m.optLong("d");
                // fall through: XHR sends its body with the response
            case "body":
                if (m.has("b")) {
                    e.resBody = m.optString("b");
                    e.resBodyLen = m.optLong("bl", e.resBody.length());
                    e.resBodyCut = m.optInt("cut") == 1;
                }
                if (m.has("bn"))
                    e.resBodyNote = m.optString("bn");
                if (k.equals("body") && m.has("d") && !e.perf)
                    e.duration = m.optLong("d");
                break;
            case "err":
                e.error = m.optString("e");
                if (m.has("d") && !e.perf)
                    e.duration = m.optLong("d");
                break;
            case "frame":
                if (e.frames == null)
                    e.frames = new ArrayList<>();
                e.frames.add(new Frame(m.optInt("o") == 1, m.optLong("s"), m.optString("d")));
                e.frameCount++;
                while (e.frames.size() > MAX_FRAMES)
                    e.frames.remove(0);
                break;
            case "close":
                e.closed = m.optInt("c") + (m.optString("r").isEmpty() ? "" : " " + m.optString("r"));
                break;
            default:
                return;
        }
        changed(e);
    }

    private void poll() {
        if (!recording) {
            polling = false;
            return;
        }
        WebView w = page == null ? null : page.get();
        if (w == null) {
            main.postDelayed(this::poll, 1000);
            return;
        }
        w.evaluateJavascript(POLL + "(" + perfOrigin + "," + perfIndex + ")", raw -> {
            try {
                Object s = raw == null ? null : new JSONTokener(raw).nextValue();
                if (s instanceof String)
                    onPerf(new JSONObject((String) s));
            } catch (JSONException ignored) {
            }
            main.postDelayed(this::poll, 1000);
        });
    }

    private void onPerf(JSONObject r) throws JSONException {
        boolean baseline = perfOrigin < 0;
        perfOrigin = r.getDouble("o");
        perfIndex = r.getInt("n");
        if (baseline || !recording)
            return; // what loaded before recording started stays out
        JSONArray list = r.getJSONArray("e");
        for (int i = 0; i < list.length(); i++) {
            JSONArray a = list.getJSONArray(i);
            String url = a.getString(0);
            long start = (long) a.getDouble(2);
            String initiator = a.getString(1);
            Entry e = match(key(url), null, start, x -> !x.perf && !"ws".equals(x.hookType), true);
            if (e == null)
                e = insert(new Entry(url, null, start));
            e.perf = true;
            e.initiator = initiator;
            e.duration = a.getDouble(3);
            e.transfer = a.getLong(4);
            e.encoded = a.getLong(5);
            e.decoded = a.getLong(6);
            if (e.status == 0 && a.getInt(7) > 0)
                e.status = a.getInt(7);
            e.protocol = a.getString(8);
            changed(e);
        }
    }

    // ---------------- entries ----------------

    private static String key(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    /** Same request seen by another source: same URL (+ method) within 10 s; newest or oldest one that's free. */
    private Entry match(String key, String method, long time, Predicate<Entry> free, boolean oldest) {
        Entry found = null;
        for (int i = entries.size() - 1, n = 0; i >= 0 && n < 400; i--, n++) {
            Entry e = entries.get(i);
            if (e.key.equals(key) && (method == null || e.method.equalsIgnoreCase(method))
                    && Math.abs(e.start - time) < 10000 && free.test(e)) {
                found = e;
                if (!oldest)
                    break;
            }
        }
        return found;
    }

    /** Adds in start-time order. */
    private Entry insert(Entry e) {
        int i = entries.size();
        while (i > 0 && entries.get(i - 1).start > e.start)
            i--;
        entries.add(i, e);
        while (entries.size() > MAX_ENTRIES)
            entries.remove(0);
        return e;
    }

    private void changed(Entry e) {
        e.version++;
        if (redrawPending)
            return;
        redrawPending = true;
        main.postDelayed(() -> {
            redrawPending = false;
            if (ui != null)
                ui.run();
            if (detailUi != null)
                detailUi.run();
        }, 250);
    }

    private static Map<String, String> map(JSONObject o) {
        if (o == null)
            return null;
        Map<String, String> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            m.put(k, o.optString(k));
        }
        return m;
    }

    private static int type(Entry e) {
        if ("ws".equals(e.hookType))
            return T_WS;
        if ("fetch".equals(e.hookType) || "xhr".equals(e.hookType))
            return T_XHR;
        if (e.mainFrame)
            return T_DOC;
        if (e.initiator != null) {
            switch (e.initiator) {
                case "fetch":
                case "xmlhttprequest":
                case "beacon":
                    return T_XHR;
                case "navigation":
                case "iframe":
                case "frame":
                    return T_DOC;
                case "script":
                    return T_JS;
                case "img":
                case "image":
                    return T_IMG;
                case "video":
                case "audio":
                case "track":
                    return T_MEDIA;
            }
        }
        String path = android.net.Uri.parse(e.url).getPath();
        path = path == null ? "" : path.toLowerCase(Locale.ROOT);
        String ext = path.substring(path.lastIndexOf('.') + 1);
        switch (ext) {
            case "js":
            case "mjs":
                return T_JS;
            case "css":
                return T_CSS;
            case "png":
            case "jpg":
            case "jpeg":
            case "gif":
            case "webp":
            case "avif":
            case "svg":
            case "ico":
            case "bmp":
                return T_IMG;
            case "mp4":
            case "webm":
            case "mp3":
            case "m4a":
            case "ogg":
            case "opus":
            case "wav":
            case "m3u8":
            case "ts":
            case "m4s":
            case "mpd":
                return T_MEDIA;
            case "html":
            case "htm":
                return T_DOC;
        }
        String accept = e.reqHeaders == null ? null : e.reqHeaders.get("Accept");
        if (accept != null) {
            if (accept.startsWith("text/html"))
                return T_DOC;
            if (accept.startsWith("text/css"))
                return T_CSS;
            if (accept.startsWith("image/"))
                return T_IMG;
        }
        return T_OTHER;
    }

    private static String size(long bytes) {
        if (bytes < 1024)
            return bytes + " B";
        if (bytes < 1024 * 1024)
            return String.format(Locale.US, "%.1f kB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private static String sizeLabel(Entry e) {
        if (e.transfer > 0)
            return size(e.transfer);
        if (e.perf && e.encoded > 0)
            return "cache";
        if (e.resBodyLen >= 0)
            return (e.resBodyCut ? "≥" : "") + size(e.resBodyLen);
        return "";
    }

    private static String statusLabel(Entry e) {
        if (e.error != null && e.status == 0)
            return "failed";
        if (e.status > 0)
            return String.valueOf(e.status);
        return e.perf ? "—" : "…";
    }

    private static int statusColor(Entry e) {
        if ((e.error != null && e.status == 0) || e.status >= 400)
            return 0xFFF28B82;
        if (e.status >= 300 && e.status != 304)
            return 0xFFFDD663;
        if (e.status > 0)
            return 0xFF81C995;
        return 0xFF9AA0A6;
    }

    private static String name(Entry e) {
        android.net.Uri u = android.net.Uri.parse(e.url);
        String path = u.getPath() == null ? "" : u.getPath();
        String last = path.endsWith("/") ? path : path.substring(path.lastIndexOf('/') + 1);
        if (last.isEmpty())
            last = u.getHost() == null ? e.url : u.getHost();
        return u.getQuery() == null ? last : last + "?" + u.getQuery();
    }

    // ---------------- UI ----------------

    /** The Network tab was opened in the console window: record until {@link #stop()}. */
    void start(Supplier<WebView> page) {
        this.page = page;
        if (recording)
            return;
        recording = true;
        perfOrigin = -1; // first poll only notes where the page's timing list ends
        hookState();
        if (!polling) {
            polling = true;
            poll();
        }
    }

    /** The console window closed. */
    void stop() {
        recording = false;
        hookState();
        ui = null;
        detailUi = null;
    }

    void clear() {
        entries.clear();
        byHookId.clear();
        if (ui != null)
            ui.run();
    }

    View view(Activity a, Supplier<WebView> page) {
        int p = Icons.dp(a, 8);
        LinearLayout pane = new LinearLayout(a);
        pane.setOrientation(LinearLayout.VERTICAL);

        LinearLayout tools = new LinearLayout(a);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(p, 0, p, 0);
        EditText filter = new EditText(a);
        filter.setHint("Filter URLs");
        filter.setHintTextColor(0xFF9AA0A6);
        filter.setTextColor(0xFFFFFFFF);
        filter.setTextSize(13);
        filter.setSingleLine();
        CheckBox bodies = new CheckBox(a);
        bodies.setText("Bodies");
        bodies.setTextColor(0xFFE8EAED);
        bodies.setChecked(hook);
        Button reload = new Button(a);
        reload.setText("Reload");
        tools.addView(filter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tools.addView(bodies);
        tools.addView(reload);
        pane.addView(tools);

        HorizontalScrollView chipScroll = new HorizontalScrollView(a);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(a);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(p, 0, p, p / 2);
        chipScroll.addView(chips);
        pane.addView(chipScroll);

        ListView list = new ListView(a);
        list.setDivider(new android.graphics.drawable.ColorDrawable(0xFF2A2B2E));
        list.setDividerHeight(1);
        pane.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        TextView footer = new TextView(a);
        footer.setTextColor(0xFF9AA0A6);
        footer.setTextSize(12);
        footer.setPadding(p * 2, p / 2, p * 2, p / 2);
        pane.addView(footer);

        final int[] chosen = {T_ALL};
        final List<Entry> shown = new ArrayList<>();
        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout row;
                TextView top, sub;
                if (convert == null) {
                    row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(p * 2, p / 2, p * 2, p / 2);
                    top = new TextView(a);
                    top.setTypeface(Typeface.MONOSPACE);
                    top.setTextSize(12);
                    top.setSingleLine();
                    top.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    sub = new TextView(a);
                    sub.setTextSize(11);
                    sub.setTextColor(0xFF9AA0A6);
                    sub.setSingleLine();
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(top);
                    row.addView(sub);
                } else {
                    row = (LinearLayout) convert;
                    top = (TextView) row.getChildAt(0);
                    sub = (TextView) row.getChildAt(1);
                }
                Entry e = shown.get(i);
                SpannableStringBuilder sb = new SpannableStringBuilder();
                String status = statusLabel(e);
                sb.append(status);
                sb.setSpan(new ForegroundColorSpan(statusColor(e)), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                do
                    sb.append(' ');
                while (sb.length() < 7);
                int m = sb.length();
                sb.append(e.method).append(' ');
                sb.setSpan(new ForegroundColorSpan(0xFF8AB4F8), m, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                int n = sb.length();
                sb.append(name(e));
                sb.setSpan(new ForegroundColorSpan(0xFFE8EAED), n, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                top.setText(sb);
                List<String> bits = new ArrayList<>();
                bits.add(TYPES[type(e)]);
                String s = sizeLabel(e);
                if (!s.isEmpty())
                    bits.add(s);
                if (e.duration >= 0)
                    bits.add(Math.round(e.duration) + " ms");
                if (e.frameCount > 0)
                    bits.add(e.frameCount + " messages");
                String host = android.net.Uri.parse(e.url).getHost();
                if (host != null)
                    bits.add(host);
                sub.setText(TextUtils.join(" · ", bits));
                return row;
            }
        };
        list.setAdapter(adapter);

        Runnable redraw = () -> {
            String f = filter.getText().toString().trim().toLowerCase(Locale.ROOT);
            boolean atEnd = list.getLastVisiblePosition() >= shown.size() - 2;
            shown.clear();
            long bytes = 0;
            for (Entry e : entries) {
                if ((chosen[0] == T_ALL || type(e) == chosen[0])
                        && (f.isEmpty() || e.url.toLowerCase(Locale.ROOT).contains(f))) {
                    shown.add(e);
                    bytes += e.transfer;
                }
            }
            adapter.notifyDataSetChanged();
            if (atEnd && !shown.isEmpty())
                list.setSelection(shown.size() - 1);
            String state = recording ? "● Recording" : "Not recording";
            footer.setText(shown.isEmpty()
                    ? state + (entries.isEmpty() ? " · Tap Reload to catch the page loading" : " · nothing matches")
                    : shown.size() + (shown.size() == entries.size() ? "" : " / " + entries.size()) + " requests · "
                    + size(bytes) + " transferred · " + state);
        };
        this.ui = redraw;

        List<TextView> chipViews = new ArrayList<>();
        for (int i = 0; i < TYPES.length; i++) {
            TextView c = new TextView(a);
            c.setText(TYPES[i]);
            c.setTextSize(12);
            c.setPadding(p + p / 2, p / 2, p + p / 2, p / 2);
            final int type = i;
            c.setOnClickListener(v -> {
                chosen[0] = type;
                for (int j = 0; j < chipViews.size(); j++)
                    styleChip(chipViews.get(j), j == type);
                redraw.run();
            });
            styleChip(c, i == T_ALL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = p / 2;
            chips.addView(c, lp);
            chipViews.add(c);
        }

        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                redraw.run();
            }
        });
        reload.setOnClickListener(v -> {
            WebView w = page.get();
            if (w != null)
                w.reload();
        });
        bodies.setOnCheckedChangeListener((v, on) -> {
            if (on == hook)
                return;
            if (on && !ClipboardBridge.supported()) {
                Toast.makeText(a, "This WebView version can't add the page script", Toast.LENGTH_LONG).show();
                v.setChecked(false);
                return;
            }
            hook = on;
            if (on) {
                installHook();
                WebView w = page.get();
                if (w != null)
                    w.reload(); // the script only gets into pages that load from now on
                Toast.makeText(a, "Reloading: fetch, XHR and WebSocket bodies are recorded from now on",
                        Toast.LENGTH_LONG).show();
            } else {
                removeHook();
            }
        });
        list.setOnItemClickListener((parent, v, i, id) -> showDetail(a, shown.get(i)));

        redraw.run();
        return pane;
    }

    private static void styleChip(TextView c, boolean on) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(999);
        bg.setColor(on ? 0xFF8AB4F8 : 0xFF2A2B2E);
        c.setBackground(bg);
        c.setTextColor(on ? 0xFF111213 : 0xFFE8EAED);
    }

    // ---------------- one request ----------------

    private void showDetail(Activity a, Entry e) {
        Dialog dialog = new Dialog(a, android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF111213);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets b = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });
        int p = Icons.dp(a, 8);

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(p * 2, 0, p, 0);
        TextView title = new TextView(a);
        title.setText(name(e));
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(15);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button close = new Button(a);
        close.setText("Close");
        header.addView(close);
        root.addView(header);

        HorizontalScrollView actionScroll = new HorizontalScrollView(a);
        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(p, 0, p, 0);
        actionScroll.addView(actions);
        root.addView(actionScroll);
        addAction(actions, "Copy URL", () -> copy(a, "URL", e.url));
        addAction(actions, "Copy as cURL", () -> copy(a, "cURL", curl(e)));
        addAction(actions, "Copy response", () -> {
            if (e.resBody == null)
                Toast.makeText(a, e.hookType == null ? "No body: turn on Bodies (fetch, XHR and WebSocket only)"
                        : "No response body recorded", Toast.LENGTH_LONG).show();
            else
                copy(a, "Response", e.resBody);
        });

        ScrollView scroll = new ScrollView(a);
        TextView text = new TextView(a);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(12);
        text.setTextColor(0xFFE8EAED);
        text.setTextIsSelectable(true);
        text.setPadding(p * 2, p, p * 2, p * 2);
        scroll.addView(text, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        final int[] shownVersion = {-1};
        Runnable redraw = () -> {
            if (shownVersion[0] == e.version)
                return; // unchanged: don't reset a text selection
            shownVersion[0] = e.version;
            text.setText(detailText(e));
        };
        detailEntry = e;
        detailUi = redraw;
        redraw.run();

        close.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            if (detailEntry == e) {
                detailEntry = null;
                detailUi = null;
            }
        });
        dialog.setContentView(root);
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        dialog.getWindow().setDecorFitsSystemWindows(false);
        dialog.show();
    }

    private static void addAction(LinearLayout row, String label, Runnable action) {
        Button b = new Button(row.getContext());
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        row.addView(b);
    }

    private static void copy(Activity a, String label, String text) {
        ClipboardManager cm = a.getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(a, label + " copied", Toast.LENGTH_SHORT).show();
    }

    private static CharSequence detailText(Entry e) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        heading(sb, "General");
        field(sb, "URL", e.url);
        field(sb, "Method", e.method);
        if (e.status > 0)
            field(sb, "Status", e.status + (e.statusText == null || e.statusText.isEmpty() ? "" : " " + e.statusText));
        if (e.error != null)
            field(sb, "Error", e.error);
        field(sb, "Type", TYPES[type(e)] + (e.initiator == null ? "" : " (initiator: " + e.initiator + ")"));
        field(sb, "Started", new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(e.start)));
        if (e.duration >= 0)
            field(sb, "Time", Math.round(e.duration) + " ms");
        if (e.perf) {
            field(sb, "Transferred", e.transfer > 0 ? size(e.transfer)
                    : e.encoded > 0 ? "0 B (from cache)" : "unknown (cross-origin, no Timing-Allow-Origin)");
            if (e.decoded > 0)
                field(sb, "Size", size(e.decoded));
        }
        if (e.protocol != null && !e.protocol.isEmpty())
            field(sb, "Protocol", e.protocol);
        if (e.closed != null)
            field(sb, "Closed", e.closed);

        Map<String, String> req = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (e.reqHeaders != null)
            req.putAll(e.reqHeaders);
        if (e.hookReqHeaders != null)
            req.putAll(e.hookReqHeaders);
        heading(sb, "Request headers");
        if (req.isEmpty())
            note(sb, "(none recorded)");
        for (Map.Entry<String, String> h : req.entrySet())
            field(sb, h.getKey(), h.getValue());
        if (e.reqBody != null || e.reqBodyNote != null) {
            heading(sb, "Request body");
            if (e.reqBodyNote != null)
                note(sb, e.reqBodyNote);
            if (e.reqBody != null)
                sb.append(pretty(e.reqBody)).append('\n');
        }

        heading(sb, "Response headers");
        if (e.resHeaders == null || e.resHeaders.isEmpty())
            note(sb, e.hookType == null ? "(only for errors, or for fetch/XHR with Bodies on)" : "(none)");
        else
            for (Map.Entry<String, String> h : new TreeMap<>(e.resHeaders).entrySet())
                field(sb, h.getKey(), h.getValue());

        if (e.frames != null) {
            heading(sb, "Messages (" + e.frameCount + (e.frameCount > e.frames.size() ? ", last " + e.frames.size() : "")
                    + ")");
            SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            for (Frame fr : e.frames) {
                int s = sb.length();
                sb.append(fr.out ? "↑ " : "↓ ").append(f.format(new Date(fr.time))).append("  ");
                sb.setSpan(new ForegroundColorSpan(fr.out ? 0xFF81C995 : 0xFF8AB4F8), s, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.append(fr.data).append('\n');
            }
        } else if (!"ws".equals(e.hookType)) {
            heading(sb, "Response body");
            if (e.resBodyNote != null)
                note(sb, e.resBodyNote);
            if (e.resBody != null) {
                if (e.resBodyCut)
                    note(sb, "(first " + e.resBody.length() + " characters)");
                sb.append(pretty(e.resBody)).append('\n');
            } else if (e.resBodyNote == null)
                note(sb, e.hookType == null ? "(turn on Bodies to record fetch and XHR bodies)" : "(not received yet)");
        }
        return sb;
    }

    private static void heading(SpannableStringBuilder sb, String text) {
        if (sb.length() > 0)
            sb.append('\n');
        int s = sb.length();
        sb.append(text).append('\n');
        sb.setSpan(new ForegroundColorSpan(0xFF8AB4F8), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new StyleSpan(Typeface.BOLD), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static void field(SpannableStringBuilder sb, String key, String value) {
        int s = sb.length();
        sb.append(key).append(": ");
        sb.setSpan(new ForegroundColorSpan(0xFF9AA0A6), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(value == null ? "" : value).append('\n');
    }

    private static void note(SpannableStringBuilder sb, String text) {
        int s = sb.length();
        sb.append(text).append('\n');
        sb.setSpan(new ForegroundColorSpan(0xFF9AA0A6), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** JSON indented; anything else as it is. */
    private static String pretty(String body) {
        String t = body.trim();
        if (t.length() > 200_000 || t.isEmpty())
            return body;
        try {
            if (t.startsWith("{"))
                return new JSONObject(t).toString(2);
            if (t.startsWith("["))
                return new JSONArray(t).toString(2);
        } catch (JSONException ignored) {
        }
        return body;
    }

    private String curl(Entry e) {
        StringBuilder c = new StringBuilder("curl ").append(q(e.url));
        if (!e.method.equals("GET"))
            c.append(" -X ").append(e.method);
        Map<String, String> h = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (e.reqHeaders != null)
            h.putAll(e.reqHeaders);
        if (e.hookReqHeaders != null)
            h.putAll(e.hookReqHeaders);
        if (!h.containsKey("Cookie") && cookies != null) {
            String ck = cookies.apply(e.url);
            if (ck != null && !ck.isEmpty())
                h.put("Cookie", ck);
        }
        for (Map.Entry<String, String> x : h.entrySet())
            c.append(" \\\n  -H ").append(q(x.getKey() + ": " + x.getValue()));
        if (e.reqBody != null)
            c.append(" \\\n  --data-raw ").append(q(e.reqBody));
        return c.toString();
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
