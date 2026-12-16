namespace Fileway.Core.Contracts;

/// <summary>Culture-independent filename order shared by the browser and the player.</summary>
public sealed class NaturalNameComparer : IComparer<string>
{
    public static NaturalNameComparer Instance { get; } = new();
    private NaturalNameComparer() { }

    public int Compare(string? x, string? y)
    {
        if (ReferenceEquals(x, y)) return 0;
        if (x is null) return -1;
        if (y is null) return 1;
        var left = x.AsSpan();
        var right = y.AsSpan();
        int padding = 0;
        while (!left.IsEmpty && !right.IsEmpty)
        {
            bool number = char.IsAsciiDigit(left[0]);
            if (number != char.IsAsciiDigit(right[0]))
                return char.ToUpperInvariant(left[0]).CompareTo(char.ToUpperInvariant(right[0]));
            int a = RunLength(left, number), b = RunLength(right, number);
            int order;
            if (number)
            {
                // Compare magnitude without parsing or overflowing even for long digit runs.
                var first = left[..a].TrimStart('0');
                var second = right[..b].TrimStart('0');
                order = first.Length.CompareTo(second.Length);
                if (order == 0) order = first.SequenceCompareTo(second);
                if (padding == 0) padding = a.CompareTo(b);
            }
            else
            {
                int length = Math.Min(a, b);
                order = left[..length].CompareTo(right[..length], StringComparison.OrdinalIgnoreCase);
                a = b = length;
            }
            if (order != 0) return order;
            left = left[a..];
            right = right[b..];
        }
        if (left.Length != right.Length) return left.Length.CompareTo(right.Length);
        return padding != 0 ? padding : string.CompareOrdinal(x, y);
    }

    private static int RunLength(ReadOnlySpan<char> text, bool number)
    {
        int length = 1;
        while (length < text.Length && char.IsAsciiDigit(text[length]) == number) length++;
        return length;
    }
}
