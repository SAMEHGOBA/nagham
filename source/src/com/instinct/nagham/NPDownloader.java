package com.instinct.nagham;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Map;

// NewPipeExtractor Downloader over plain HttpURLConnection (no okhttp dependency).
public class NPDownloader extends Downloader {
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0";

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        HttpURLConnection c = (HttpURLConnection) new URL(request.url()).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            for (Map.Entry<String, List<String>> e : request.headers().entrySet()) {
                for (String v : e.getValue()) c.addRequestProperty(e.getKey(), v);
            }
            c.setRequestMethod(request.httpMethod());
            byte[] data = request.dataToSend();
            if (data != null && data.length > 0) {
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) { os.write(data); }
            }
            int code = c.getResponseCode();
            String msg = c.getResponseMessage();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
                in.close();
            }
            String body = bos.toString("UTF-8");
            Map<String, List<String>> headers = c.getHeaderFields();
            String latestUrl = c.getURL().toString();
            if (code == 429) throw new ReCaptchaException("reCaptcha challenge", latestUrl);
            return new Response(code, msg, headers, body, latestUrl);
        } finally {
            c.disconnect();
        }
    }
}
