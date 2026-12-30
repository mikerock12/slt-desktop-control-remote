using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace SltDesktopControlRemote.Core;

public sealed record PortSelectionResult(int Port, bool ChangedFromPreferred, string Reason);

public static class PortSelector
{
    public const int PreferredRangeStart = ProtocolConstants.DefaultPort; // 59420
    public const int PreferredRangeEnd = 59469;
    public const int ExtendedRangeEnd = 59999;

    /// <summary>
    /// Ports reserved by sibling Smells Like Tech applications (including AI Hub Studio)
    /// and common local web/AI services so the host never collides with them.
    /// </summary>
    public static readonly IReadOnlySet<int> ReservedPorts = new HashSet<int>
    {
        // Smells Like Tech AI Hub Studio (Dashboard, Mobile, Ollama, Gateway, SSH tunnel)
        8765, 8766, 11434, 11435, 11437,
        // Common local services & dev servers
        3000, 5000, 5173, 7860, 8000, 8080, 8188, 8443, 8888, 9000
    };

    public static bool IsReservedPort(int port) => ReservedPorts.Contains(port);

    public static HashSet<int> GetActiveTcpPorts()
    {
        var active = new HashSet<int>();
        try
        {
            var props = IPGlobalProperties.GetIPGlobalProperties();
            foreach (var ep in props.GetActiveTcpListeners())
                active.Add(ep.Port);
            foreach (var conn in props.GetActiveTcpConnections())
                active.Add(conn.LocalEndPoint.Port);
        }
        catch
        {
            // Fallback to direct socket bind probe when IPGlobalProperties is restricted
        }
        return active;
    }

    public static bool IsPortAvailable(int port, ISet<int>? activePorts = null)
    {
        if (port is < 1024 or > 65535 || IsReservedPort(port))
            return false;

        if (activePorts is not null && activePorts.Contains(port))
            return false;

        TcpListener? probe = null;
        try
        {
            probe = new TcpListener(IPAddress.Any, port);
            probe.ExclusiveAddressUse = true;
            probe.Start();
            return true;
        }
        catch (SocketException)
        {
            return false;
        }
        finally
        {
            try { probe?.Stop(); } catch { /* ignore */ }
        }
    }

    public static PortSelectionResult SelectAvailablePort(
        int preferredPort = ProtocolConstants.DefaultPort,
        bool allowCustomPort = false,
        Func<int, bool>? availabilityProbe = null)
    {
        var activePorts = availabilityProbe is null ? GetActiveTcpPorts() : null;
        bool Probe(int p) => p is >= 1024 and <= 65535 &&
                             !IsReservedPort(p) &&
                             (availabilityProbe?.Invoke(p) ?? IsPortAvailable(p, activePorts));

        if (allowCustomPort && preferredPort is >= 1024 and <= 65535)
        {
            if (IsReservedPort(preferredPort))
            {
                var fallback = FindFirstInDedicatedRange(Probe);
                return new PortSelectionResult(
                    fallback,
                    ChangedFromPreferred: true,
                    Reason: $"Porta {preferredPort} é reservada por outro serviço local (ex.: AI Hub Studio). Porta livre {fallback} selecionada.");
            }

            if (Probe(preferredPort))
            {
                return new PortSelectionResult(
                    preferredPort,
                    ChangedFromPreferred: false,
                    Reason: $"Porta TCP {preferredPort} verificada e disponível.");
            }

            var alt = FindFirstInDedicatedRange(Probe);
            return new PortSelectionResult(
                alt,
                ChangedFromPreferred: true,
                Reason: $"Porta {preferredPort} já está em uso por outro programa. Porta livre {alt} selecionada.");
        }

        // Default / automatic mode: always check dedicated SLT Desktop Control Remote range first (59420..59469)
        var chosen = FindFirstInDedicatedRange(Probe);
        if (preferredPort == chosen)
        {
            return new PortSelectionResult(
                chosen,
                ChangedFromPreferred: false,
                Reason: $"Porta TCP {chosen} verificada e disponível.");
        }

        var reason = IsReservedPort(preferredPort)
            ? $"Porta anterior {preferredPort} é reservada por outro aplicativo local. Porta livre {chosen} selecionada."
            : preferredPort is >= PreferredRangeStart and <= PreferredRangeEnd
                ? $"Porta {preferredPort} em uso por outro programa. Porta livre {chosen} selecionada."
                : $"Verificação de portas selecionou a porta dedicada {chosen} (anterior: {preferredPort}).";

        return new PortSelectionResult(chosen, ChangedFromPreferred: true, Reason: reason);
    }

    private static int FindFirstInDedicatedRange(Func<int, bool> probe)
    {
        for (var port = PreferredRangeStart; port <= PreferredRangeEnd; port++)
        {
            if (probe(port))
                return port;
        }

        for (var port = PreferredRangeEnd + 1; port <= ExtendedRangeEnd; port++)
        {
            if (probe(port))
                return port;
        }

        throw new InvalidOperationException("Nenhuma porta TCP disponível na faixa dedicada do servidor LAN.");
    }
}
