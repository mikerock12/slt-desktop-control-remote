using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace SltDesktopControlRemote.Core;

public sealed record LanInterfaceInfo(string Name, string Description, string IpAddress, int Priority);

public static class NetworkHelper
{
    private static readonly string[] VirtualKeywords =
    [
        "vethernet", "wsl", "hyper-v", "virtualbox", "vmware", "docker", "zerotier", "tailscale", "loopback", "nordlynx", "wireguard", "tap-", "radmin"
    ];

    public static List<LanInterfaceInfo> GetLocalLanAddresses()
    {
        var results = new List<LanInterfaceInfo>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

            var props = nic.GetIPProperties();
            var hasGateway = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(g.Address));
            var descLower = $"{nic.Name} {nic.Description}".ToLowerInvariant();
            var isVirtual = VirtualKeywords.Any(k => descLower.Contains(k, StringComparison.Ordinal));

            foreach (var unicast in props.UnicastAddresses)
            {
                if (unicast.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                var ip = unicast.Address.ToString();
                if (ip.StartsWith("127.", StringComparison.Ordinal) || ip.StartsWith("169.254.", StringComparison.Ordinal)) continue;

                var priority = 100;
                if (isVirtual) priority += 50;
                if (!hasGateway) priority += 20;
                if (nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211) priority -= 15;
                else if (nic.NetworkInterfaceType == NetworkInterfaceType.Ethernet) priority -= 10;
                if (ip.StartsWith("192.168.", StringComparison.Ordinal)) priority -= 5;
                else if (ip.StartsWith("10.", StringComparison.Ordinal)) priority -= 3;

                results.Add(new LanInterfaceInfo(nic.Name, nic.Description, ip, priority));
            }
        }

        return results
            .OrderBy(r => r.Priority)
            .ThenBy(r => r.IpAddress, StringComparer.Ordinal)
            .ToList();
    }
}
