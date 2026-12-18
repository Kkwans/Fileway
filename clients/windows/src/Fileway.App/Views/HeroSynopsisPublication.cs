namespace Fileway.App.Views;

// A late synopsis can move the centered actions. Keep it pending until the
// row is settled; a retired slide may never publish or carry text forward.
internal sealed class HeroSynopsisPublication
{
    private string? _pending;

    internal bool HasPending => _pending is not null;

    internal void Offer(string? text)
    {
        if (!string.IsNullOrWhiteSpace(text)) _pending = text;
    }

    internal string? Take(bool ownsSlide, bool actionBusy)
    {
        if (ownsSlide && actionBusy) return null;
        var result = ownsSlide ? _pending : null;
        _pending = null;
        return result;
    }

    internal static bool ActionBusy(bool pointerOver, bool pressed, bool keyboardOrProgrammaticFocus, bool flyoutOpen) =>
        pointerOver || pressed || keyboardOrProgrammaticFocus || flyoutOpen;
}
