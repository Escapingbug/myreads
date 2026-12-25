package io.myreads.app.sources;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayDeque;
import org.json.JSONArray;
import org.json.JSONObject;

/** Loads only the built-in source's pages using the site's own browser session and search form. */
@CapacitorPlugin(name = "Shuba69")
public final class Shuba69Plugin extends Plugin {
    private static final String HOME = "https://www.69shuba.com";
    private static final String SEARCH = "/modules/article/search.php";
    private static final int MAX_HTML = 8 * 1024 * 1024;
    private static final long LOAD_TIMEOUT_MS = 90_000;
    private static final long CHALLENGE_TIMEOUT_MS = 120_000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Load> queue = new ArrayDeque<>();
    private Load active;
    private boolean destroyed;

    @PluginMethod public void request(PluginCall call) {
        String id = call.getString("id", "");
        String url = call.getString("url", "");
        String keyword = call.getString("keyword");
        Uri uri = Uri.parse(url);
        String path = uri.getEncodedPath();
        boolean search = SEARCH.equals(path);
        if (!id.matches("[a-zA-Z0-9-]{1,80}") || !site(uri) || path == null ||
                !(search || path.matches("/book/[0-9]{1,12}(?:\\.htm|/)") || path.matches("/txt/[0-9]{1,12}/[0-9]{1,16}")) ||
                (keyword != null && (!search || keyword.trim().isEmpty() || keyword.length() > 200))) {
            call.reject("69 书吧请求无效");
            return;
        }
        main.post(() -> {
            if (destroyed) { call.reject("应用已关闭"); return; }
            if (queue.size() >= 8) { call.reject("69 书吧请求过多，请稍后重试"); return; }
            queue.add(new Load(call, id, url, keyword));
            next();
        });
    }

    @PluginMethod public void cancel(PluginCall call) {
        String id = call.getString("id", "");
        main.post(() -> {
            queue.removeIf(load -> {
                if (!load.id.equals(id)) return false;
                load.call.reject("已取消 69 书吧请求");
                return true;
            });
            if (active != null && active.id.equals(id)) active.finish(null, "已取消 69 书吧请求");
            call.resolve();
        });
    }

    private static boolean httpsHost(Uri uri, String host) {
        return uri != null && "https".equals(uri.getScheme()) && host.equals(uri.getHost()) &&
                uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private static boolean site(Uri uri) {
        return httpsHost(uri, "www.69shuba.com") || httpsHost(uri, "69shuba.com");
    }

    private static boolean challengeHost(Uri uri) {
        return httpsHost(uri, "challenges.cloudflare.com");
    }

    private static boolean navigable(Uri uri) {
        if (uri == null) return false;
        if ("about".equals(uri.getScheme())) return true;
        return site(uri) || challengeHost(uri);
    }

    private void next() {
        if (destroyed || active != null || queue.isEmpty()) return;
        active = queue.remove();
        try { active.start(); }
        catch (RuntimeException error) { active.finish(null, "无法打开 69 书吧，请检查系统 WebView"); }
    }

    @Override protected void handleOnDestroy() {
        main.post(() -> {
            destroyed = true;
            for (Load load : queue) load.call.reject("应用已关闭");
            queue.clear();
            if (active != null) active.finish(null, "应用已关闭");
        });
    }

    private final class Load {
        final PluginCall call;
        final String id, url, keyword;
        final Runnable timeout = () -> finish(null, "69 书吧连接或验证超时，请重试");
        WebView view;
        AlertDialog dialog;
        boolean submitted, waitingForSearch, finished, hadHttpError;
        int navigation, httpStatus;

        Load(PluginCall call, String id, String url, String keyword) {
            this.call = call;
            this.id = id;
            this.url = url;
            this.keyword = keyword;
        }

        void start() {
            Activity activity = getActivity();
            if (activity == null || activity.isFinishing()) {
                finish(null, "应用已关闭");
                return;
            }
            view = new WebView(activity);
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setDomStorageEnabled(true);
            view.getSettings().setAllowFileAccess(false);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            cookies.setAcceptThirdPartyCookies(view, true);
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) {
                    return request.isForMainFrame() && !navigable(request.getUrl());
                }
                @Override public void onPageStarted(WebView web, String location, Bitmap icon) {
                    navigation++;
                    waitingForSearch = false;
                    hadHttpError = false;
                    httpStatus = 0;
                    Uri target = Uri.parse(location);
                    if (!navigable(target)) main.post(() -> finish(null, "69 书吧页面跳转到未知地址"));
                }
                @Override public void onPageFinished(WebView web, String location) {
                    if (!finished && navigable(Uri.parse(location)))
                        inspect(navigation);
                }
                @Override public void onReceivedHttpError(WebView web, WebResourceRequest request, WebResourceResponse response) {
                    if (!request.isForMainFrame()) return;
                    httpStatus = response.getStatusCode();
                    hadHttpError = httpStatus != 403;
                }
                @Override public void onReceivedError(WebView web, WebResourceRequest request, WebResourceError error) {
                    if (request.isForMainFrame()) main.post(() -> finish(null, "无法连接 69 书吧，请检查网络后重试"));
                }
                @Override public boolean onRenderProcessGone(WebView web, RenderProcessGoneDetail detail) {
                    main.post(() -> finish(null, "69 书吧网页已关闭，请重试"));
                    return true;
                }
            });
            ViewGroup root = activity.findViewById(android.R.id.content);
            if (root != null) {
                view.setAlpha(0f);
                root.addView(view, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            armTimeout(LOAD_TIMEOUT_MS);
            view.loadUrl(keyword != null ? HOME + SEARCH : url);
        }

        private void armTimeout(long delay) {
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, delay);
        }

        private void inspect(int generation) {
            if (finished || generation != navigation || waitingForSearch || view == null || view.getUrl() == null) return;
            Uri current = Uri.parse(view.getUrl());
            if (!navigable(current)) return;
            if (challengeHost(current)) {
                showChallenge();
                armTimeout(CHALLENGE_TIMEOUT_MS);
                main.postDelayed(() -> inspect(generation), 900);
                return;
            }
            if (!site(current)) return;
            view.evaluateJavascript("""
                (() => {
                  if (!document.body || document.readyState === 'loading') return 'wait';
                  const title = document.title.trim();
                  if (/just a moment|attention required|verify you are human|请完成验证/i.test(title) ||
                      document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running'))
                    return 'challenge';
                  return location.pathname;
                })()
                """, value -> {
                if (finished || generation != navigation) return;
                if ("\"wait\"".equals(value)) {
                    main.postDelayed(() -> inspect(generation), 300);
                    return;
                }
                if ("\"challenge\"".equals(value)) {
                    showChallenge();
                    armTimeout(CHALLENGE_TIMEOUT_MS);
                    main.postDelayed(() -> inspect(generation), 900);
                    return;
                }
                if (hadHttpError) {
                    finish(null, "69 书吧页面当前不可用，请稍后重试");
                    return;
                }
                if (keyword != null && !submitted) {
                    submitSearch(generation);
                    return;
                }
                view.evaluateJavascript("""
                    (() => {
                      const copy = document.documentElement.cloneNode(true);
                      copy.querySelectorAll('script, style, iframe, noscript').forEach(node => node.remove());
                      const html = copy.outerHTML;
                      return html.length <= 8388608 ? html : null;
                    })()
                    """, json -> {
                    if (finished || generation != navigation) return;
                    try {
                        if (json == null || json.length() > MAX_HTML * 2) throw new IllegalArgumentException();
                        String html = new JSONArray("[" + json + "]").optString(0, "");
                        if (html.trim().isEmpty() || html.length() > MAX_HTML || "null".equals(json)) throw new IllegalArgumentException();
                        CookieManager.getInstance().flush();
                        finish(html, null);
                    } catch (Exception error) { finish(null, "无法读取 69 书吧页面"); }
                });
            });
        }

        private void submitSearch(int generation) {
            waitingForSearch = true;
            submitted = true;
            view.evaluateJavascript("""
                ((keyword) => {
                  const input = document.querySelector('form[name="articlesearch"] input[name="searchkey"]') ||
                    document.querySelector('form input[name="searchkey"]');
                  const form = input?.form;
                  if (!form || new URL(form.action).origin !== location.origin ||
                      new URL(form.action).pathname !== '/modules/article/search.php') return false;
                  input.value = keyword;
                  input.dispatchEvent(new Event("input", { bubbles: true }));
                  const submit = form.querySelector('button[type="submit"], input[type="submit"]');
                  if (typeof form.requestSubmit === 'function') form.requestSubmit(submit || undefined);
                  else if (submit) submit.click();
                  else HTMLFormElement.prototype.submit.call(form);
                  return true;
                })(%s)
                """.replace("%s", JSONObject.quote(keyword)), submittedForm -> {
                if (!finished && generation == navigation && !"true".equals(submittedForm))
                    finish(null, "69 书吧的搜索表单已变化");
            });
        }

        private void showChallenge() {
            if (dialog != null || view == null) return;
            Activity activity = getActivity();
            if (activity == null || activity.isFinishing()) {
                finish(null, "应用已关闭");
                return;
            }
            if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
            view.setAlpha(1f);
            dialog = new AlertDialog.Builder(activity)
                    .setTitle("69 书吧站点验证")
                    .setView(view)
                    .setNegativeButton("取消", (window, which) -> finish(null, "已取消站点验证"))
                    .create();
            dialog.setOnCancelListener(window -> finish(null, "已取消站点验证"));
            dialog.show();
            if (dialog.getWindow() != null)
                dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        void finish(String html, String error) {
            if (finished) return;
            finished = true;
            main.removeCallbacks(timeout);
            if (dialog != null) dialog.dismiss();
            if (view != null) {
                if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
                view.stopLoading();
                view.destroy();
            }
            if (error == null) call.resolve(new JSObject().put("html", html));
            else call.reject(error);
            active = null;
            next();
        }
    }
}
