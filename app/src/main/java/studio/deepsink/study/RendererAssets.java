package studio.deepsink.study;

import android.content.res.AssetManager;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Serves the bundled renderer only; every other request gets an empty local response. */
final class RendererAssets {
    static final String ORIGIN = "https://deepmilk.local";

    static String assetPath(String scheme, String host, String path) {
        return "https".equals(scheme) && "deepmilk.local".equals(host)
                && path != null && !path.contains("..") ? "chat-renderer" + path : null;
    }

    static String mimeType(String path) {
        return path.endsWith(".js") ? "application/javascript"
                : path.endsWith(".css") ? "text/css"
                : path.endsWith(".woff2") ? "font/woff2"
                : path.endsWith(".woff") ? "font/woff"
                : path.endsWith(".ttf") ? "font/ttf" : "text/html";
    }

    static WebResourceResponse open(AssetManager assets, Uri uri) {
        String path = assetPath(uri.getScheme(), uri.getHost(), uri.getPath());
        if (path != null) {
            try {
                return new WebResourceResponse(mimeType(path), "UTF-8", assets.open(path));
            } catch (IOException missing) { /* Keep failed requests offline as well. */ }
        }
        return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
    }

    private RendererAssets() {}
}
