using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace SltDesktopControlRemote.Host;

public sealed class HostSettings
{
    private static readonly byte[] PasswordEntropy = "SLT-DCR-Windows-Host-v1"u8.ToArray();
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };

    public bool MinimizeToTray { get; set; } = true;
    public int Port { get; set; } = 59420;
    public bool UseCustomPort { get; set; }
    public string? ProtectedPassword { get; set; }
    public string? ProtectedIdentity { get; set; }

    private static string SettingsDirectory => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Smells Like Tech",
        "SLT Desktop Control Remote");

    private static string SettingsPath => Path.Combine(SettingsDirectory, "settings.json");

    public static HostSettings Load()
    {
        try
        {
            if (!File.Exists(SettingsPath)) return new HostSettings();
            return JsonSerializer.Deserialize<HostSettings>(File.ReadAllText(SettingsPath), JsonOptions) ?? new HostSettings();
        }
        catch
        {
            return new HostSettings();
        }
    }

    public string? LoadPassword()
    {
        try
        {
            if (string.IsNullOrWhiteSpace(ProtectedPassword)) return null;
            var encrypted = Convert.FromBase64String(ProtectedPassword);
            var plain = ProtectedData.Unprotect(encrypted, PasswordEntropy, DataProtectionScope.CurrentUser);
            try
            {
                return Encoding.UTF8.GetString(plain);
            }
            finally
            {
                CryptographicOperations.ZeroMemory(plain);
            }
        }
        catch
        {
            return null;
        }
    }

    public byte[]? LoadIdentity()
    {
        try
        {
            if (string.IsNullOrWhiteSpace(ProtectedIdentity)) return null;
            return ProtectedData.Unprotect(Convert.FromBase64String(ProtectedIdentity), PasswordEntropy, DataProtectionScope.CurrentUser);
        }
        catch
        {
            return null;
        }
    }

    public void SaveIdentity(byte[] privateKey)
    {
        var encrypted = ProtectedData.Protect(privateKey, PasswordEntropy, DataProtectionScope.CurrentUser);
        ProtectedIdentity = Convert.ToBase64String(encrypted);
    }

    public void SavePassword(string password)
    {
        var plain = Encoding.UTF8.GetBytes(password);
        try
        {
            var encrypted = ProtectedData.Protect(plain, PasswordEntropy, DataProtectionScope.CurrentUser);
            ProtectedPassword = Convert.ToBase64String(encrypted);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(plain);
        }
    }

    public void Save()
    {
        Directory.CreateDirectory(SettingsDirectory);
        var tempPath = SettingsPath + ".tmp";
        File.WriteAllText(tempPath, JsonSerializer.Serialize(this, JsonOptions), new UTF8Encoding(false));
        File.Move(tempPath, SettingsPath, true);
    }
}
