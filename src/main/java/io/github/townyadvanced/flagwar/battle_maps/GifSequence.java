package io.github.townyadvanced.flagwar.battle_maps;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

final class GifSequence implements AutoCloseable {
    private static final String METADATA = "javax_imageio_gif_image_1.0";
    private final ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
    private final ImageOutputStream output;
    private final int delay;
    private boolean first = true;

    GifSequence(Path path, int delay) throws IOException {
        this.delay = delay;
        output = ImageIO.createImageOutputStream(path.toFile());
        writer.setOutput(output);
        writer.prepareWriteSequence(null);
    }

    void write(BufferedImage image) throws IOException {
        var params = writer.getDefaultWriteParam();
        var metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), params);
        var root = (IIOMetadataNode) metadata.getAsTree(METADATA);
        var control = new IIOMetadataNode("GraphicControlExtension");
        control.setAttribute("disposalMethod", "doNotDispose");
        control.setAttribute("userInputFlag", "FALSE");
        control.setAttribute("transparentColorFlag", "FALSE");
        control.setAttribute("delayTime", Integer.toString(delay));
        control.setAttribute("transparentColorIndex", "0");
        var oldControl = root.getElementsByTagName("GraphicControlExtension").item(0);
        if (oldControl == null) root.appendChild(control);
        else root.replaceChild(control, oldControl);
        if (first) {
            var extensions = new IIOMetadataNode("ApplicationExtensions");
            var loop = new IIOMetadataNode("ApplicationExtension");
            loop.setAttribute("applicationID", "NETSCAPE");
            loop.setAttribute("authenticationCode", "2.0");
            loop.setUserObject(new byte[]{1, 0, 0});
            extensions.appendChild(loop);
            root.appendChild(extensions);
        }
        metadata.setFromTree(METADATA, root);
        writer.writeToSequence(new IIOImage(image, null, metadata), params);
        first = false;
    }

    @Override
    public void close() throws IOException {
        try (output) {
            if (!first) writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
    }
}
