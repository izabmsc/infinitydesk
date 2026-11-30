import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import javax.imageio.ImageIO;

/** Ícone vetorial simples de infinito, renderizado no formato ICO para o launcher nativo. */
class IconMaker {
    public static void main(String[] args) throws Exception {
        var image=new BufferedImage(256,256,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(20,20,new Color(0,178,220),230,230,new Color(21,87,229)));
        g.fill(new RoundRectangle2D.Double(0,0,256,256,60,60));
        var curve=new Path2D.Double();
        for(int i=0;i<=600;i++) { double t=2*Math.PI*i/600,den=1+Math.sin(t)*Math.sin(t),x=128+88*Math.cos(t)/den,y=128+88*Math.sin(t)*Math.cos(t)/den;
            if(i==0)curve.moveTo(x,y);else curve.lineTo(x,y); }
        curve.closePath();g.setColor(Color.WHITE);g.setStroke(new BasicStroke(24,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));g.draw(curve);g.dispose();
        var data=new ByteArrayOutputStream();ImageIO.write(image,"png",data);byte[] png=data.toByteArray();
        var header=ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        header.putShort((short)0).putShort((short)1).putShort((short)1).put((byte)0).put((byte)0).put((byte)0).put((byte)0).putShort((short)1).putShort((short)32).putInt(png.length).putInt(22);
        Path output=Path.of(args[0]);Files.createDirectories(output.toAbsolutePath().getParent());
        try(var out=Files.newOutputStream(output)) { out.write(header.array());out.write(png); }
    }
}
