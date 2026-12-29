using System.Net.Http;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text.Json;

namespace SltDesktopControlRemote.Host;

public sealed record AppUpdateInfo(string CurrentVersion, string LatestVersion, string ReleaseUrl)
{
    public bool UpdateAvailable => Core.ReleaseVersionComparer.Compare(LatestVersion, CurrentVersion) > 0;
}

public static class AppUpdateChecker
{
    private const string LatestReleaseApi = "https://api.github.com/repos/mikerock12/slt-desktop-control-remote/releases/latest";

    public static string CurrentVersion
    {
        get
        {
            var version = Assembly.GetExecutingAssembly().GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
            return version?.Split('+')[0] ?? "1.1.0";
        }
    }

    public static async Task<AppUpdateInfo> CheckAsync(CancellationToken cancellationToken = default)
    {
        using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(15) };
        http.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
        http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("SLT-Desktop-Control-Remote", CurrentVersion));
        using var response = await http.GetAsync(LatestReleaseApi, cancellationToken);
        response.EnsureSuccessStatusCode();
        await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
        using var json = await JsonDocument.ParseAsync(stream, cancellationToken: cancellationToken);
        var latest = json.RootElement.GetProperty("tag_name").GetString()?.TrimStart('v')
            ?? throw new InvalidOperationException("A release não informou uma versão.");
        var url = json.RootElement.GetProperty("html_url").GetString()
            ?? "https://github.com/mikerock12/slt-desktop-control-remote/releases/latest";
        return new AppUpdateInfo(CurrentVersion, latest, url);
    }
}
