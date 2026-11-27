package com.iisquare.fs.base.web.util;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.font.GlyphVector;
import java.awt.geom.QuadCurve2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;
import java.util.Random;

public class VerifyCodeUtil {
    // 使用到Algerian字体，系统里没有的话需要安装字体，字体只显示大写，去掉了1,0,i,o几个容易混淆的字符
    public static final String VERIFY_CODES = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final Color[] CAPTCHA_COLORS = new Color[]{
        new Color(20, 137, 132), new Color(52, 109, 224),
        new Color(220, 72, 75), new Color(210, 118, 32),
        new Color(127, 87, 217), new Color(126, 135, 48)
    };


    /**
     * 使用系统默认字符源生成验证码
     *
     * @param verifySize 验证码长度
     * @return
     */
    public static String generateVerifyCode(int verifySize) {
        return generateVerifyCode(verifySize, VERIFY_CODES);
    }

    /**
     * 使用指定源生成验证码
     *
     * @param verifySize 验证码长度
     * @param sources    验证码字符源
     * @return
     */
    public static String generateVerifyCode(int verifySize, String sources) {
        if (sources == null || sources.length() == 0) {
            sources = VERIFY_CODES;
        }
        int codesLen = sources.length();
        Random rand = new Random(System.currentTimeMillis());
        StringBuilder verifyCode = new StringBuilder(verifySize);
        for (int i = 0; i < verifySize; i++) {
            verifyCode.append(sources.charAt(rand.nextInt(codesLen - 1)));
        }
        return verifyCode.toString();
    }

    /**
     * 生成随机验证码文件,并返回验证码值
     *
     * @param w
     * @param h
     * @param outputFile
     * @param verifySize
     * @return
     * @throws IOException
     */
    public static String outputVerifyImage(int w, int h, File outputFile, int verifySize) throws IOException {
        String verifyCode = generateVerifyCode(verifySize);
        outputImage(w, h, outputFile, verifyCode);
        return verifyCode;
    }

    /**
     * 输出随机验证码图片流,并返回验证码值
     *
     * @param w
     * @param h
     * @param os
     * @param verifySize
     * @return
     * @throws IOException
     */
    public static String outputVerifyImage(int w, int h, OutputStream os, int verifySize) throws IOException {
        String verifyCode = generateVerifyCode(verifySize);
        outputImage(w, h, os, verifyCode);
        return verifyCode;
    }

    /**
     * 生成指定验证码图像文件
     *
     * @param w
     * @param h
     * @param outputFile
     * @param code
     * @throws IOException
     */
    public static void outputImage(int w, int h, File outputFile, String code) throws IOException {
        if (outputFile == null) {
            return;
        }
        File dir = outputFile.getParentFile();
        if (!dir.exists()) {
            dir.mkdirs();
        }
        try {
            outputFile.createNewFile();
            FileOutputStream fos = new FileOutputStream(outputFile);
            outputImage(w, h, fos, code);
            fos.close();
        } catch (IOException e) {
            throw e;
        }
    }

    /**
     * 生成指定验证码图像为Base64格式
     *
     * @param w
     * @param h
     * @param code
     * @throws IOException
     */
    public static String outputImage(int w, int h, String code) throws IOException {
        try (ByteArrayOutputStream os = new ByteArrayOutputStream()) {
            outputImage(w, h, os, code);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(os.toByteArray());
        }
    }

    /**
     * 输出指定验证码图片流
     *
     * @param w
     * @param h
     * @param os
     * @param code
     * @throws IOException
     */
    public static void outputImage(int w, int h, OutputStream os, String code) throws IOException {
        int verifySize = code.length();
        // 使用带透明通道的画布，验证码可直接叠加在输入框背景上
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random();
        Graphics2D g2 = image.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // 使用低透明度曲线和细小柔光噪点代替铺满画面的干扰线
        g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 4; i++) {
            Color color = withAlpha(CAPTCHA_COLORS[random.nextInt(CAPTCHA_COLORS.length)], 55 + random.nextInt(36));
            int startY = random.nextInt(h);
            int endY = random.nextInt(h);
            g2.setColor(color);
            g2.draw(new QuadCurve2D.Float(
                -8, startY,
                w / 2f, startY + random.nextInt(24) - 12,
                w + 8, endY
            ));
        }

        // 添加少量空心小圆，呼应字符的空心轮廓
        for (int i = 0; i < 4; i++) {
            int diameter = 4 + random.nextInt(4);
            int x = random.nextInt(w - diameter);
            int y = random.nextInt(h - diameter);
            g2.setColor(withAlpha(CAPTCHA_COLORS[random.nextInt(CAPTCHA_COLORS.length)], 90 + random.nextInt(51)));
            g2.drawOval(x, y, diameter, diameter);
        }

        int dotCount = Math.max(36, w * h / 65);
        for (int i = 0; i < dotCount; i++) {
            Color color = withAlpha(CAPTCHA_COLORS[random.nextInt(CAPTCHA_COLORS.length)], 24 + random.nextInt(34));
            int size = random.nextFloat() < 0.12f ? 2 : 1;
            g2.setColor(color);
            g2.fillOval(random.nextInt(w - size), random.nextInt(h - size), size, size);
        }

        int fontSize = Math.max(18, h - 8);
        Font font = new Font("Algerian", Font.BOLD | Font.ITALIC, fontSize);
        if (!"Algerian".equalsIgnoreCase(font.getFamily())) {
            font = new Font(Font.SANS_SERIF, Font.BOLD | Font.ITALIC, fontSize);
        }
        g2.setFont(font);
        FontMetrics metrics = g2.getFontMetrics(font);
        int slotWidth = (w - 10) / verifySize;
        for (int i = 0; i < verifySize; i++) {
            String text = String.valueOf(code.charAt(i));
            int charWidth = metrics.charWidth(code.charAt(i));
            int x = 5 + i * slotWidth + Math.max(0, (slotWidth - charWidth) / 2) + random.nextInt(3) - 1;
            int baseline = Math.max(metrics.getAscent(), (h - metrics.getHeight()) / 2 + metrics.getAscent())
                + random.nextInt(3) - 1;
            double angle = (random.nextDouble() - 0.5d) * 0.36d;

            Graphics2D glyph = (Graphics2D) g2.create();
            glyph.setFont(font);
            glyph.setColor(withAlpha(CAPTCHA_COLORS[random.nextInt(CAPTCHA_COLORS.length)], 242 + random.nextInt(14)));
            glyph.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            glyph.rotate(angle, x + charWidth / 2d, baseline - metrics.getAscent() / 2d);
            GlyphVector glyphVector = font.createGlyphVector(glyph.getFontRenderContext(), text);
            glyph.draw(glyphVector.getOutline(x, baseline));
            glyph.dispose();
        }

        // 在字符上方增加极淡的细线，提升识别干扰但不过度遮挡
        g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 2; i++) {
            Color color = withAlpha(CAPTCHA_COLORS[random.nextInt(CAPTCHA_COLORS.length)], 58 + random.nextInt(35));
            int startX = random.nextInt(w / 4);
            int startY = random.nextInt(h);
            int endX = w / 2 + random.nextInt(w / 2);
            int endY = random.nextInt(h);
            g2.setColor(color);
            g2.drawLine(startX, startY, endX, endY);
        }

        g2.dispose();
        ImageIO.write(image, "png", os);
    }

    private static Color withAlpha(Color color, int alpha) {
        return new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.min(255, Math.max(0, alpha)));
    }

    public static void main(String[] args) throws IOException {
        File dir = new File("F:/verifies");
        int w = 200, h = 80;
        for (int i = 0; i < 50; i++) {
            String verifyCode = generateVerifyCode(4);
            File file = new File(dir, verifyCode + ".png");
            outputImage(w, h, file, verifyCode);
        }
    }
}
