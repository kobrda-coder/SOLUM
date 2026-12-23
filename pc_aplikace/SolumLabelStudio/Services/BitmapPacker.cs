using SolumLabelStudio.Models;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace SolumLabelStudio.Services;

public static class BitmapPacker
{
    private static readonly (byte Code, byte R, byte G, byte B)[] Palette =
    {
        (0x00, 16, 16, 16),
        (0x01, 247, 244, 234),
        (0x02, 224, 177, 0),
        (0x03, 178, 34, 34),
    };

    public static byte[] LoadAndPack(string imagePath, PanelProfile profile)
    {
        var source = LoadPreview(imagePath, profile);
        var pixels = new byte[profile.Width * profile.Height * 4];
        source.CopyPixels(pixels, profile.Width * 4, 0);

        var packed = new byte[profile.PackedLength];
        var physicalWidth = profile.PhysicalWidth;
        var physicalHeight = profile.PhysicalHeight;
        var bytesPerLine = physicalWidth / 4;

        for (var physicalY = 0; physicalY < physicalHeight; physicalY++)
        {
            for (var group = 0; group < bytesPerLine; group++)
            {
                byte value = 0;
                for (var pixelIndex = 0; pixelIndex < 4; pixelIndex++)
                {
                    var physicalX = group * 4 + pixelIndex;
                    var logicalX = physicalY;
                    var logicalY = profile.UsesBigBitmapProtocol
                        ? physicalWidth - 1 - physicalX
                        : physicalX;
                    var offset = (logicalY * profile.Width + logicalX) * 4;
                    var code = NearestPaletteCode(pixels[offset + 2], pixels[offset + 1], pixels[offset]);
                    value = (byte)((value << 2) | (code & 0x03));
                }

                packed[physicalY * bytesPerLine + group] = value;
            }
        }

        return packed;
    }

    public static BitmapSource LoadPreview(string imagePath, PanelProfile profile)
    {
        var bitmap = new BitmapImage();
        bitmap.BeginInit();
        bitmap.CacheOption = BitmapCacheOption.OnLoad;
        bitmap.UriSource = new Uri(imagePath, UriKind.Absolute);
        bitmap.DecodePixelWidth = profile.Width;
        bitmap.DecodePixelHeight = profile.Height;
        bitmap.EndInit();
        bitmap.Freeze();

        var drawing = new DrawingVisual();
        using (var context = drawing.RenderOpen())
        {
            context.DrawImage(bitmap, new System.Windows.Rect(0, 0, profile.Width, profile.Height));
        }

        var target = new RenderTargetBitmap(
            profile.Width,
            profile.Height,
            96,
            96,
            PixelFormats.Pbgra32);
        target.Render(drawing);
        target.Freeze();
        return target;
    }

    private static byte NearestPaletteCode(byte r, byte g, byte b)
    {
        var bestCode = Palette[0].Code;
        var bestDistance = int.MaxValue;
        foreach (var item in Palette)
        {
            var dr = r - item.R;
            var dg = g - item.G;
            var db = b - item.B;
            var distance = dr * dr + dg * dg + db * db;
            if (distance < bestDistance)
            {
                bestDistance = distance;
                bestCode = item.Code;
            }
        }

        return bestCode;
    }
}
