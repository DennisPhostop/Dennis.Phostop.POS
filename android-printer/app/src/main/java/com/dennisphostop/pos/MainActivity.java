package com.dennisphostop.pos;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {
    private static final String POS_URL = "https://dennisphostop.github.io/Dennis.Phostop.POS/";
    private static final int BLUETOOTH_PERMISSION_REQUEST = 4102;
    private static final int STORAGE_PERMISSION_REQUEST = 4103;
    private WebView webView;
    private FrameLayout webViewContainer;
    private PrinterBridge printerBridge;
    private int rendererRecoveryAttempts = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestBluetoothPermissions();
        requestStoragePermission();

        webViewContainer = new FrameLayout(this);
        setContentView(webViewContainer);
        loadPosPage();
        printerBridge.autoConnectLastPrinter();
    }

    private void loadPosPage() {
        if (isFinishing() || isDestroyed() || webViewContainer == null) return;

        WebView nextWebView = new WebView(this);
        nextWebView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        WebSettings settings = nextWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        webView = nextWebView;
        if (printerBridge == null) printerBridge = new PrinterBridge(this, nextWebView);
        else printerBridge.attachWebView(nextWebView);
        nextWebView.addJavascriptInterface(printerBridge, "AndroidPrinter");
        nextWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("dennisphostop.github.io".equalsIgnoreCase(uri.getHost())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (view == webView && request.isForMainFrame()) {
                    showNativeError("The POS page could not load. Check Wi-Fi or mobile data, then try again.");
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            android.webkit.WebResourceResponse response) {
                super.onReceivedHttpError(view, request, response);
                if (view == webView && request.isForMainFrame() && response.getStatusCode() >= 500) {
                    showNativeError("The POS server is temporarily unavailable. Please try again.");
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (view == webView && POS_URL.equals(url)) {
                    webViewContainer.postDelayed(() -> {
                        if (view == webView) rendererRecoveryAttempts = 0;
                    }, 60_000);
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                boolean wasCurrent = view == webView;
                Log.e(
                        "PhoStopPOS",
                        "WebView renderer exited; didCrash=" + detail.didCrash()
                                + ", priorityAtExit=" + detail.rendererPriorityAtExit()
                );
                destroyWebView(view);
                if (!wasCurrent) return true;
                rendererRecoveryAttempts++;
                if (rendererRecoveryAttempts <= 2) {
                    webViewContainer.postDelayed(() -> loadPosPage(), 2500);
                } else {
                    showNativeError("The POS page stopped unexpectedly. Tap Retry to reopen it.");
                }
                return true;
            }
        });
        nextWebView.setWebChromeClient(new WebChromeClient());
        webViewContainer.removeAllViews();
        webViewContainer.addView(nextWebView);
        nextWebView.loadUrl(POS_URL);
    }

    private void removeWebView(WebView view) {
        if (view == null) return;
        view.removeJavascriptInterface("AndroidPrinter");
        view.stopLoading();
        destroyWebView(view);
    }

    private void destroyWebView(WebView view) {
        if (view == webView) {
            webView = null;
            if (printerBridge != null) printerBridge.attachWebView(null);
        }
        if (webViewContainer != null) webViewContainer.removeView(view);
        view.destroy();
    }

    private void showNativeError(String message) {
        if (webViewContainer == null || isFinishing()) return;
        if (webView != null) removeWebView(webView);
        webViewContainer.removeAllViews();

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding, padding, padding);
        panel.setBackgroundColor(0xFF07090D);

        TextView title = new TextView(this);
        title.setText("Pho Stop POS");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(24);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView details = new TextView(this);
        details.setText(message);
        details.setTextColor(0xFFCFD5E2);
        details.setTextSize(16);
        details.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = padding / 2;
        panel.addView(details, detailParams);

        Button retry = new Button(this);
        retry.setText("Retry POS");
        retry.setOnClickListener(ignored -> {
            rendererRecoveryAttempts = 0;
            loadPosPage();
        });
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryParams.topMargin = padding / 2;
        panel.addView(retry, retryParams);
        webViewContainer.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (printerBridge != null) printerBridge.autoConnectLastPrinter();
    }

    @Override
    protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == BLUETOOTH_PERMISSION_REQUEST
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED
                && printerBridge != null) {
            printerBridge.autoConnectLastPrinter();
        }
    }

    private void requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissions(new String[]{
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
            }, BLUETOOTH_PERMISSION_REQUEST);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, BLUETOOTH_PERMISSION_REQUEST);
        }
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORAGE_PERMISSION_REQUEST);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        removeWebView(webView);
        if (printerBridge != null) printerBridge.shutdown();
        super.onDestroy();
    }

    public static class PrinterBridge {
        private static final UUID SERIAL_PORT_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
        private static final String PRINTER_PREFS = "printer_preferences";
        private static final String LAST_PRINTER_ADDRESS = "last_printer_address";
        private static final String LAST_PRINTER_NAME = "last_printer_name";
        private final Activity activity;
        private final Context context;
        private volatile WebView webView;
        private final BluetoothAdapter adapter;
        private final SharedPreferences preferences;
        private BluetoothSocket socket;
        private OutputStream outputStream;
        private String connectedName = "";
        private String connectedAddress = "";
        private final AtomicBoolean autoConnecting = new AtomicBoolean();
        private volatile boolean closed;

        PrinterBridge(Activity activity, WebView webView) {
            this.activity = activity;
            this.context = activity;
            this.webView = webView;
            BluetoothManager manager = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
            this.adapter = manager == null ? null : manager.getAdapter();
            this.preferences = activity.getSharedPreferences(PRINTER_PREFS, Context.MODE_PRIVATE);
        }

        void attachWebView(WebView nextWebView) {
            this.webView = nextWebView;
        }

        private boolean hasConnectPermission() {
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }

        private String success(String message) {
            try {
                return new JSONObject().put("ok", true).put("message", message).put("name", connectedName).toString();
            } catch (Exception error) {
                return "{\"ok\":true}";
            }
        }

        private String failure(String message) {
            try {
                return new JSONObject().put("ok", false).put("message", message).toString();
            } catch (Exception error) {
                return "{\"ok\":false,\"message\":\"Printer error\"}";
            }
        }

        @JavascriptInterface
        public String getPairedDevices() {
            if (adapter == null) return failure("Bluetooth is not available on this tablet.");
            if (!adapter.isEnabled()) return failure("Turn on Bluetooth in Redmi settings first.");
            if (!hasConnectPermission()) return failure("Allow Nearby devices permission, then reopen Printer Setup.");

            try {
                JSONArray devices = new JSONArray();
                Set<BluetoothDevice> bondedDevices = adapter.getBondedDevices();
                for (BluetoothDevice device : bondedDevices) {
                    JSONObject item = new JSONObject();
                    item.put("name", device.getName() == null ? "Bluetooth device" : device.getName());
                    item.put("address", device.getAddress());
                    devices.put(item);
                }
                return new JSONObject().put("ok", true).put("devices", devices).toString();
            } catch (Exception error) {
                return failure("Could not read paired Bluetooth devices: " + error.getMessage());
            }
        }

        @JavascriptInterface
        public synchronized String connect(String address) {
            if (closed) return failure("Printer session is closed.");
            if (adapter == null) return failure("Bluetooth is not available on this tablet.");
            if (!adapter.isEnabled()) return failure("Turn on Bluetooth in Redmi settings first.");
            if (!hasConnectPermission()) return failure("Allow Nearby devices permission, then try again.");
            if (address == null || address.trim().isEmpty()) return failure("Select MRBOSS E2000 first.");

            close();
            BluetoothDevice device;
            try {
                device = adapter.getRemoteDevice(address.trim());
                socket = device.createRfcommSocketToServiceRecord(SERIAL_PORT_UUID);
                socket.connect();
            } catch (Exception secureError) {
                close();
                try {
                    device = adapter.getRemoteDevice(address.trim());
                    socket = device.createInsecureRfcommSocketToServiceRecord(SERIAL_PORT_UUID);
                    socket.connect();
                } catch (Exception insecureError) {
                    close();
                    return failure("Cannot connect to MRBOSS E2000. Confirm it is paired and not connected to another device.");
                }
            }

            try {
                outputStream = socket.getOutputStream();
                connectedName = device.getName() == null ? "MRBOSS E2000" : device.getName();
                connectedAddress = device.getAddress();
                preferences.edit()
                        .putString(LAST_PRINTER_ADDRESS, connectedAddress)
                        .putString(LAST_PRINTER_NAME, connectedName)
                        .apply();
                return success("Connected");
            } catch (IOException error) {
                close();
                return failure("Connected, but the printer output channel could not be opened.");
            }
        }

        @JavascriptInterface
        public synchronized String getConnectionStatus() {
            try {
                boolean connected = socket != null && socket.isConnected() && outputStream != null;
                return new JSONObject()
                        .put("ok", true)
                        .put("connected", connected)
                        .put("connecting", autoConnecting.get())
                        .put("name", connected ? connectedName : preferences.getString(LAST_PRINTER_NAME, ""))
                        .put("address", connected ? connectedAddress : "")
                        .put("rememberedAddress", preferences.getString(LAST_PRINTER_ADDRESS, ""))
                        .toString();
            } catch (Exception error) {
                return failure("Could not read printer connection status.");
            }
        }

        void autoConnectLastPrinter() {
            if (closed || !autoConnecting.compareAndSet(false, true)) return;
            new Thread(() -> {
                try {
                    if (connectRememberedPrinter()) {
                        Thread.sleep(1200);
                        connectRememberedPrinter();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    autoConnecting.set(false);
                }
            }, "pos-printer-reconnect").start();
        }

        private synchronized boolean connectRememberedPrinter() {
            if (closed || (socket != null && socket.isConnected() && outputStream != null)) return false;
            if (adapter == null || !hasConnectPermission() || !adapter.isEnabled()) return false;
            String address = preferences.getString(LAST_PRINTER_ADDRESS, "");
            if (address == null || address.trim().isEmpty()) return false;
            return !connect(address).contains("\"ok\":true");
        }

        void shutdown() {
            closed = true;
            new Thread(this::close, "pos-printer-close").start();
        }

        @JavascriptInterface
        public synchronized String printBase64(String payload) {
            if (closed) return failure("Printer session is closed.");
            if (socket == null || !socket.isConnected() || outputStream == null) {
                String rememberedAddress = preferences.getString(LAST_PRINTER_ADDRESS, "");
                if (rememberedAddress == null || rememberedAddress.trim().isEmpty()) {
                    return failure("Printer is not connected. Open Setup > Printer Setup and connect MRBOSS E2000.");
                }
                String reconnectResult = connect(rememberedAddress);
                if (!reconnectResult.contains("\"ok\":true")) return reconnectResult;
            }
            try {
                byte[] bytes = Base64.decode(payload, Base64.DEFAULT);
                outputStream.write(bytes);
                outputStream.flush();
                return success("Printed");
            } catch (Exception error) {
                close();
                return failure("Printing failed. Reconnect MRBOSS E2000 and try again.");
            }
        }

        @JavascriptInterface
        public String printPage(String requestedJobName) {
            final String jobName = requestedJobName == null || requestedJobName.trim().isEmpty()
                    ? "Pho Stop POS Report"
                    : requestedJobName.trim();
            final PrintManager printManager = (PrintManager) activity.getSystemService(Context.PRINT_SERVICE);
            if (printManager == null) return failure("Android print service is not available on this tablet.");
            WebView target = webView;
            if (target == null) return failure("The POS page is reopening. Try again after it loads.");
            try {
                activity.runOnUiThread(() -> {
                    if (target != webView) return;
                    PrintDocumentAdapter adapter = target.createPrintDocumentAdapter(jobName);
                    printManager.print(jobName, adapter, new PrintAttributes.Builder().build());
                });
                return success("Print dialog opened.");
            } catch (Exception error) {
                return failure(error.getMessage() == null ? "Unable to open the print dialog." : error.getMessage());
            }
        }

        private String safeFileName(String value) {
            String name = value == null ? "report.xls" : value.replaceAll("[\\\\/:*?\"<>|]", "-").trim();
            return name.isEmpty() ? "report.xls" : name;
        }

        @JavascriptInterface
        public String saveBase64File(String requestedName, String mimeType, String base64Data) {
            final String fileName = safeFileName(requestedName);
            final String resolvedMimeType = mimeType == null || mimeType.trim().isEmpty()
                    ? "application/octet-stream"
                    : mimeType.trim();
            try {
                byte[] data = Base64.decode(base64Data, Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    values.put(MediaStore.Downloads.MIME_TYPE, resolvedMimeType);
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pho Stop POS");
                    values.put(MediaStore.Downloads.IS_PENDING, 1);

                    Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) return failure("Could not create the report file in Downloads.");
                    try (OutputStream stream = context.getContentResolver().openOutputStream(uri)) {
                        if (stream == null) throw new IOException("Could not open the report file.");
                        stream.write(data);
                    } catch (Exception error) {
                        context.getContentResolver().delete(uri, null, null);
                        throw error;
                    }
                    values.clear();
                    values.put(MediaStore.Downloads.IS_PENDING, 0);
                    context.getContentResolver().update(uri, values, null, null);
                } else {
                    File directory = new File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "Pho Stop POS"
                    );
                    if (!directory.exists() && !directory.mkdirs()) {
                        return failure("Could not create Downloads/Pho Stop POS.");
                    }
                    try (OutputStream stream = new FileOutputStream(new File(directory, fileName))) {
                        stream.write(data);
                    }
                }
                return success("Saved to Downloads/Pho Stop POS/" + fileName);
            } catch (Exception error) {
                return failure(error.getMessage() == null ? "Excel download failed." : error.getMessage());
            }
        }

        @JavascriptInterface
        public synchronized String disconnect() {
            close();
            preferences.edit()
                    .remove(LAST_PRINTER_ADDRESS)
                    .remove(LAST_PRINTER_NAME)
                    .apply();
            return success("Disconnected");
        }

        synchronized void close() {
            try {
                if (outputStream != null) outputStream.close();
            } catch (IOException ignored) {
            }
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
            outputStream = null;
            socket = null;
            connectedName = "";
            connectedAddress = "";
        }
    }
}
