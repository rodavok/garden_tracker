package io.github.rodavok.garden;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 1;

    private SharedPreferences prefs;
    private WebView web;
    private LinearLayout errorView;
    private TextView errorText;
    private ValueCallback<Uri[]> fileCallback;
    private boolean failed;

    private String server() {
        String s = prefs.getString("server", null);
        return s != null ? s : BuildConfig.DEFAULT_SERVER;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("garden", MODE_PRIVATE);

        int bg = getResources().getColor(R.color.bg, getTheme());
        int fg = getResources().getColor(R.color.fg, getTheme());

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bg);

        web = new WebView(this);
        web.setBackgroundColor(bg);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chooser());
        // Exports (<a download>) are handed to the phone's browser.
        web.setDownloadListener((url, ua, cd, mime, len) -> openExternal(url));
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        errorView = new LinearLayout(this);
        errorView.setOrientation(LinearLayout.VERTICAL);
        errorView.setGravity(Gravity.CENTER);
        errorView.setPadding(48, 48, 48, 48);
        errorView.setBackgroundColor(bg);
        errorView.setVisibility(View.GONE);
        TextView title = new TextView(this);
        title.setText("Can't reach your server");
        title.setTextSize(22);
        title.setTextColor(fg);
        title.setGravity(Gravity.CENTER);
        errorText = new TextView(this);
        errorText.setTextColor(fg);
        errorText.setGravity(Gravity.CENTER);
        errorText.setPadding(0, 16, 0, 32);
        Button retry = new Button(this);
        retry.setText("Try again");
        retry.setOnClickListener(v -> load());
        Button change = new Button(this);
        change.setText("Change server address");
        change.setOnClickListener(v -> changeServer());
        errorView.addView(title);
        errorView.addView(errorText);
        errorView.addView(retry);
        errorView.addView(change);
        root.addView(errorView, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        if (b != null) web.restoreState(b); else load();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    private void load() {
        failed = false;
        errorView.setVisibility(View.GONE);
        web.loadUrl(server());
    }

    private void changeServer() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(server());
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
            .setTitle("Server address")
            .setView(input)
            .setPositiveButton("Save", (d, w) -> {
                String s = ServerAddress.normalize(input.getText().toString());
                if (s != null) {
                    prefs.edit().putString("server", s).apply();
                    load();
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {}
    }

    @Override
    public void onBackPressed() {
        if (errorView.getVisibility() == View.VISIBLE) { finish(); return; }
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ_FILE || fileCallback == null) { super.onActivityResult(req, res, data); return; }
        fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
        fileCallback = null;
    }

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            String url = r.getUrl().toString();
            if (ServerAddress.isOurs(server(), url)) return false;
            openExternal(url);
            return true;
        }

        @Override
        public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (!r.isForMainFrame()) return;
            failed = true;
            errorText.setText(server() + "\n\n" + e.getDescription());
            errorView.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView v, String url) {
            if (!failed) errorView.setVisibility(View.GONE);
        }
    }

    private class Chooser extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = cb;
            try {
                startActivityForResult(p.createIntent(), REQ_FILE);
            } catch (Exception e) {
                fileCallback = null;
                return false;
            }
            return true;
        }
    }
}
