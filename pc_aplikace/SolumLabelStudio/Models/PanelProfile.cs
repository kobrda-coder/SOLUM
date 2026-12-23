namespace SolumLabelStudio.Models;

public sealed record PanelProfile(
    string Id,
    string Title,
    ushort Width,
    ushort Height,
    int PhysicalWidth,
    int PhysicalHeight,
    int ChunkHeaderSize,
    int MaxChunkData,
    bool UsesBigBitmapProtocol)
{
    public int PackedLength => Width * Height / 4;

    public static readonly PanelProfile Small = new(
        "small",
        "Small 360 x 184",
        360,
        184,
        184,
        360,
        2,
        72,
        false);

    public static readonly PanelProfile Big = new(
        "big",
        "Big 480 x 800",
        480,
        800,
        800,
        480,
        4,
        76,
        true);

    public static IReadOnlyList<PanelProfile> All { get; } = new[] { Small, Big };

    public static PanelProfile FromId(string? id)
    {
        return All.FirstOrDefault(p => string.Equals(p.Id, id, StringComparison.OrdinalIgnoreCase)) ?? Small;
    }
}
