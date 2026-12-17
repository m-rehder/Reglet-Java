package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.pdf.internal.PageDrawing;
import com.maganati.reglet.pdf.internal.PdfTag;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** The page renderer as the CSS layout draws with it. */
record PdfPageDrawing(PdfPageRenderer renderer, PdfImageManager images) implements PageDrawing {
    @Override
    public void fillRectangle(double x, double y, double width, double height, Color color) {
        renderer.fillRectangle(x, y, width, height, color);
    }

    @Override
    public void fillRoundedRectangle(double x, double y, double width, double height, double radius, Color color) {
        renderer.fillRoundedRectangle(x, y, width, height, radius, color);
    }

    @Override
    public void strokeRoundedRectangle(double x, double y, double width, double height, double radius, double lineWidth, Color color) {
        renderer.strokeRoundedRectangle(x, y, width, height, radius, lineWidth, color);
    }

    @Override
    public void drawLine(double x1, double y1, double x2, double y2, Color color, double width, TextUnderlineStyle style) {
        renderer.drawLine(x1, y1, x2, y2, color, width, style);
    }

    @Override
    public void drawRule(Color color, double x1, double x2, double y, double thickness, TextUnderlineStyle style) {
        renderer.drawRule(color, x1, x2, y, thickness, style);
    }

    @Override
    public void writeLine(PdfCanvasFont font, String text, double fontSize, Color color, double x, double y, double characterSpacing) {
        renderer.writeLine(renderer.fonts().font(font.family(), font.bold(), font.italic()), text, fontSize, color, x, y, characterSpacing, 100, null);
    }

    @Override
    public void drawImage(ImageBlock image, double width, double height, double x, double y) {
        renderer.drawImage(images.image(image).resourceName(), width, height, x, y);
    }

    @Override
    public void drawSvg(byte[] data, double x, double y, double width, double height, Consumer<String> warn) {
        List<String> warnings = new ArrayList<>();
        SvgDrawing drawing = SvgConverter.tryConvert(data, renderer::alphaState, warnings, renderer::renderSvgText, renderer::registerSvgGradient,
            renderer::registerSvgPattern, (bytes, type) -> {
                PdfPageRenderer.RegisteredImage registered = renderer.registerSvgImage(bytes, type);
                return registered != null ? new PdfImageHandle(registered.resourceName(), registered.width(), registered.height()) : null;
            }, renderer.registerForm, renderer.registerMask, renderer.registerAlphaMask);
        warnings.forEach(warn);
        if (drawing != null) {
            renderer.drawVector(drawing, width, height, x, y);
        }
    }

    @Override
    public void addLinkAnnotation(String target, double x1, double x2, double baseline, double fontSize, PdfTag tag) {
        renderer.addLinkAnnotation(target, x1, x2, baseline, fontSize, tag);
    }

    @Override
    public void beginClip(double x, double y, double width, double height) {
        renderer.beginClip(x, y, width, height);
    }

    @Override
    public void endClip() {
        renderer.endClip();
    }

    @Override
    public void beginTranslation(double dx, double dy) {
        renderer.beginTranslation(dx, dy);
    }

    @Override
    public void endTranslation() {
        renderer.endTranslation();
    }

    @Override
    public void beginArtifact() {
        renderer.beginArtifact();
    }

    @Override
    public void endArtifact() {
        renderer.endArtifact();
    }

    @Override
    public void beginTagged(PdfTag tag, long key) {
        renderer.beginTagged(tag, key);
    }

    @Override
    public void endTagged() {
        renderer.endTagged();
    }
}
