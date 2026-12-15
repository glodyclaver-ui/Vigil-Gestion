package fr.vigil.gestion.commun;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.Map;

/** QR code en SVG (vectoriel, net à l'impression des étiquettes). Aucun texte utilisateur injecté sans échappement. */
public final class Qr {
    private Qr() {}

    public static String svg(String contenu, String legende) {
        try {
            BitMatrix m = new QRCodeWriter().encode(contenu, BarcodeFormat.QR_CODE, 0, 0,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
            int w = m.getWidth();
            int h = m.getHeight();
            int bas = legende == null ? 0 : 6;
            StringBuilder p = new StringBuilder();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if (m.get(x, y)) p.append('M').append(x).append(' ').append(y).append("h1v1h-1z");
                }
            }
            StringBuilder s = new StringBuilder();
            s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(w).append(' ').append(h + bas)
             .append("\" shape-rendering=\"crispEdges\"><rect width=\"100%\" height=\"100%\" fill=\"#fff\"/>")
             .append("<path fill=\"#000\" d=\"").append(p).append("\"/>");
            if (legende != null) {
                s.append("<text x=\"").append(w / 2.0).append("\" y=\"").append(h + 3.5)
                 .append("\" font-family=\"monospace\" font-size=\"3.2\" text-anchor=\"middle\">").append(echapper(legende)).append("</text>");
            }
            return s.append("</svg>").toString();
        } catch (Exception e) {
            throw new IllegalStateException("QR impossible.", e);
        }
    }

    static String echapper(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
