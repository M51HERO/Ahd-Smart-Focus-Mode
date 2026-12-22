using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Covenant.Bridge;

public enum ReplayDecision
{
    Accepted,
    ReplayDetected,
    StaleSequence
}

/// <summary>Durable nonce and per-direction sequence ledger for one pairing generation.</summary>
public sealed class DurableReplayLedger
{
    private const int MaxEntries = 8192;
    private static readonly TimeSpan Retention = TimeSpan.FromHours(48);
    private readonly string _path;
    private readonly object _gate = new();
    private readonly string _mutexName;

    public DurableReplayLedger(string path)
    {
        if (string.IsNullOrWhiteSpace(path)) throw new ArgumentException("Ledger path is required.", nameof(path));
        _path = Path.GetFullPath(path);
        // A named mutex coordinates distinct ledger instances and processes using this path.
        var lockKey = Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(_path.ToUpperInvariant())));
        _mutexName = "CovenantReplayLedger_" + lockKey;
    }

    public ReplayDecision TryAccept(
        ReadOnlySpan<byte> pairId,
        string direction,
        ReadOnlySpan<byte> nonce,
        ulong sequence,
        DateTimeOffset now)
    {
        if (pairId.Length != 16) throw new ArgumentException("Pair ID must be 16 bytes.", nameof(pairId));
        if (nonce.Length != 16) throw new ArgumentException("Nonce must be 16 bytes.", nameof(nonce));
        if (direction is not ("phone_to_pc" or "pc_to_phone")) throw new ArgumentException("Invalid direction.", nameof(direction));
        if (sequence == 0) throw new ArgumentOutOfRangeException(nameof(sequence));

        lock (_gate)
        {
            using var mutex = new Mutex(false, _mutexName);
            var ownsMutex = false;
            try
            {
                try { ownsMutex = mutex.WaitOne(); }
                catch (AbandonedMutexException) { ownsMutex = true; }

                // Always reload while holding the cross-instance lock. A long-lived listener must
                // not make decisions from state another process has already advanced.
                var candidate = Load(_path);
                candidate.Expire(now);
                var pairKey = Convert.ToHexString(pairId);
                var directionKey = pairKey + "|" + direction;
                var nonceKey = directionKey + "|" + Convert.ToHexString(nonce);
                if (candidate.Nonces.ContainsKey(nonceKey)) return ReplayDecision.ReplayDetected;
                if (candidate.Sequences.TryGetValue(directionKey, out var last) && sequence <= last) return ReplayDecision.StaleSequence;
                if (candidate.Nonces.Count >= MaxEntries) return ReplayDecision.ReplayDetected;

                candidate.Sequences[directionKey] = sequence;
                candidate.Nonces[nonceKey] = now.ToUnixTimeSeconds();
                Save(_path, candidate);
                return ReplayDecision.Accepted;
            }
            finally
            {
                if (ownsMutex) mutex.ReleaseMutex();
            }
        }
    }

    private static LedgerState Load(string path)
    {
        if (!File.Exists(path)) return new LedgerState();
        try
        {
            var json = File.ReadAllText(path);
            return JsonSerializer.Deserialize<LedgerState>(json) ?? new LedgerState();
        }
        catch (JsonException)
        {
            throw new InvalidDataException("The replay ledger is not valid JSON.");
        }
    }

    private static void Save(string path, LedgerState state)
    {
        var directory = Path.GetDirectoryName(path);
        if (!string.IsNullOrEmpty(directory)) Directory.CreateDirectory(directory);
        var temporary = path + ".tmp";
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(state));
        using (var stream = new FileStream(temporary, FileMode.Create, FileAccess.Write, FileShare.None, 4096, FileOptions.WriteThrough))
        {
            stream.Write(bytes);
            stream.Flush(flushToDisk: true);
        }
        File.Move(temporary, path, overwrite: true);
    }

    private sealed class LedgerState
    {
        public Dictionary<string, ulong> Sequences { get; set; } = new(StringComparer.Ordinal);
        public Dictionary<string, long> Nonces { get; set; } = new(StringComparer.Ordinal);

        public LedgerState Clone() => new()
        {
            Sequences = new Dictionary<string, ulong>(Sequences, StringComparer.Ordinal),
            Nonces = new Dictionary<string, long>(Nonces, StringComparer.Ordinal)
        };

        public void Expire(DateTimeOffset now)
        {
            var cutoff = now.Subtract(Retention).ToUnixTimeSeconds();
            foreach (var entry in Nonces.Where(entry => entry.Value < cutoff).ToArray()) Nonces.Remove(entry.Key);
        }
    }
}
