package com.dreammemo.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dream Memo WebView 호스트.
 *
 * 사진 첨부(input type=file) 오류 수정 내용:
 *  - 기존 코드는 params.createIntent() 하나에만 의존했고,
 *    onActivityResult 에서 data.getData() 만 읽었다.
 *    사진을 여러 장 고르면 Android 사진 선택기는 결과를 ClipData 로만 돌려주고
 *    getData() 는 null 이라 fileCallback 에 null 이 전달되어 "아무 일도 일어나지 않던" 문제.
 *  - 지금은 ACTION_GET_CONTENT + CATEGORY_OPENABLE 로 직접 선택기를 만들고,
 *    결과는 getClipData() → getData() → parseResult() 순서로 모두 확인한다.
 *  - 어떤 경우에도 fileCallback 을 먼저 비우고 응답하므로, 취소/오류 후에
 *    input 이 영구히 잠기는 일이 없다.
 */
public class MainActivity extends AppCompatActivity {
    private static final String TAG = "DreamMemo";
    private static final int FILE_REQ = 1001;

    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        // 사진 선택기(SAF)가 돌려준 content:// 를 WebView 가 읽으려면 content 접근이 필요하다.
        // 파일 URL 에서의 교차 출처 접근은 쓰지 않으므로 기본값(꺼짐)을 그대로 둔다.

        // debug APK 전용: 문제 생겼을 때 adb/chrome://inspect 로 확인할 수 있게 둔다.
        WebView.setWebContentsDebuggingEnabled(true);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                // 이전 요청이 응답 없이 남아 있으면 먼저 정리한다.
                if (fileCallback != null) {
                    try {
                        fileCallback.onReceiveValue(null);
                    } catch (Exception ignored) {
                    }
                    fileCallback = null;
                }
                fileCallback = callback;

                if (launchPicker(params)) return true;

                // 선택 화면을 어떤 경로로도 열 수 없을 때도 input 이 잠기지 않게 null 응답
                ValueCallback<Uri[]> cb = fileCallback;
                fileCallback = null;
                if (cb != null) {
                    try {
                        cb.onReceiveValue(null);
                    } catch (Exception ignored) {
                    }
                }
                toast("사진 선택 화면을 열 수 없습니다. 잠시 후 다시 시도해 주세요.");
                return false;
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    /**
     * 1순위: 직접 만든 ACTION_GET_CONTENT 선택기
     * 2순위: WebView 기본 인텐트(params.createIntent())
     */
    private boolean launchPicker(WebChromeClient.FileChooserParams params) {
        try {
            startActivityForResult(buildPickerIntent(params), FILE_REQ);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "ACTION_GET_CONTENT 선택기 열기 실패", e);
        }

        if (params != null) {
            try {
                Intent fallback = params.createIntent();
                if (fallback != null) {
                    if (isMultiple(params)) {
                        fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    }
                    startActivityForResult(fallback, FILE_REQ);
                    return true;
                }
            } catch (Exception e) {
                Log.w(TAG, "params.createIntent() 실패", e);
            }
        }
        return false;
    }

    private Intent buildPickerIntent(WebChromeClient.FileChooserParams params) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(pickMimeType(params));
        if (isMultiple(params)) {
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        return Intent.createChooser(intent, "사진 선택");
    }

    /** input accept 에 image/* 가 있으면 사진만, 아니면 전체 파일 */
    private static String pickMimeType(WebChromeClient.FileChooserParams params) {
        String[] accept = null;
        try {
            if (params != null) accept = params.getAcceptTypes();
        } catch (Exception ignored) {
        }
        if (accept != null) {
            for (String a : accept) {
                if (a == null) continue;
                for (String part : a.split(",")) {
                    String type = part.trim().toLowerCase(Locale.ROOT);
                    if (type.isEmpty()) continue;
                    if (type.equals("image/*") || type.startsWith("image/")) return "image/*";
                }
            }
        }
        return "*/*";
    }

    private static boolean isMultiple(WebChromeClient.FileChooserParams params) {
        try {
            return params != null
                && params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != FILE_REQ) return;

        // 응답 전에 콜백을 먼저 떼어낸다 — 취소/오류에도 input 이 잠기지 않는다.
        ValueCallback<Uri[]> callback = fileCallback;
        fileCallback = null;

        Uri[] results = null;
        if (res == Activity.RESULT_OK) {
            results = collectUris(data);                    // 1) ClipData + Data 직접 처리
            if (results == null) {
                try {                                        // 2) WebView 기본 파서
                    results = WebChromeClient.FileChooserParams.parseResult(res, data);
                } catch (Exception e) {
                    Log.w(TAG, "parseResult 실패", e);
                }
            }
            if (results != null && results.length == 0) results = null;
        }

        boolean delivered = false;
        if (callback != null) {
            try {
                callback.onReceiveValue(results);
                delivered = true;
            } catch (Exception e) {
                Log.w(TAG, "onReceiveValue 실패", e);
                try {
                    callback.onReceiveValue(null);
                } catch (Exception ignored) {
                }
            }
        }

        if (delivered && res == Activity.RESULT_OK && results == null) {
            toast("사진을 가져오지 못했습니다. 다시 시도해 주세요.");
        }
    }

    /** 여러 장(ClipData)과 한 장(getData)을 모두 모은다. 읽을 수 없는 항목은 걸러낸다. */
    private Uri[] collectUris(Intent data) {
        if (data == null) return null;

        List<Uri> uris = new ArrayList<>();
        ClipData clip = null;
        try {
            clip = data.getClipData();
        } catch (Exception ignored) {
        }
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = null;
                try {
                    ClipData.Item item = clip.getItemAt(i);
                    if (item != null) uri = item.getUri();
                } catch (Exception ignored) {
                }
                if (uri != null && !uris.contains(uri)) uris.add(uri);
            }
        }

        Uri single = null;
        try {
            single = data.getData();
        } catch (Exception ignored) {
        }
        if (single != null && !uris.contains(single)) uris.add(0, single);

        if (uris.isEmpty()) return null;

        List<Uri> readable = new ArrayList<>();
        for (Uri uri : uris) {
            if (canRead(uri)) readable.add(uri);
        }
        if (readable.size() < uris.size()) {
            Log.w(TAG, "읽을 수 없는 uri " + (uris.size() - readable.size()) + "개 제외");
        }
        if (readable.isEmpty()) return null;

        return readable.toArray(new Uri[0]);
    }

    private boolean canRead(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            return in != null;
        } catch (Exception e) {
            Log.w(TAG, "uri 읽기 실패: " + uri, e);
            return false;
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
