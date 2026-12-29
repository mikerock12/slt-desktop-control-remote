namespace SltDesktopControlRemote.Core;

public static class ReleaseVersionComparer
{
    public static int Compare(string left, string right)
    {
        static int[] Parse(string value) => value.TrimStart('v').Split('-')[0]
            .Split('.').Select(part => int.TryParse(part, out var number) ? number : 0).ToArray();
        var a = Parse(left);
        var b = Parse(right);
        for (var i = 0; i < Math.Max(a.Length, b.Length); i++)
        {
            var result = a.ElementAtOrDefault(i).CompareTo(b.ElementAtOrDefault(i));
            if (result != 0) return result;
        }
        return 0;
    }
}
