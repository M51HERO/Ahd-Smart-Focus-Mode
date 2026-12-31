using System.Text;
using Covenant.Bridge;
using Microsoft.Data.Sqlite;

namespace Covenant;

internal static class AppLocalization
{
    internal const string Completed = "Completed";
    internal const string Open = "Open";
}

internal static class Program
{
    internal static readonly byte[] PairId = Enumerable.Range(0, 16).Select(value => (byte)value).ToArray();
    internal static readonly byte[] Secret = Enumerable.Range(32, 32).Select(value => (byte)value).ToArray();

    private static async Task<int> Main(string[] args)
    {
        var step = 0;
        try
        {
            var recovery = args switch
            {
                [] => false,
                ["recovery"] => true,
                _ => throw new ArgumentException()
            };
            var utf8 = new UTF8Encoding(false, true);
            using var input = new StreamReader(Console.OpenStandardInput(), utf8, detectEncodingFromByteOrderMarks: false);
            using var output = new StreamWriter(Console.OpenStandardOutput(), utf8) { AutoFlush = true, NewLine = "\n" };
            using var credentials = new BridgePairCredentials(Secret, PairId);
            var directory = Directory.CreateTempSubdirectory("covenant-bridge-peer-");
            try
            {
                var path = Path.Combine(directory.FullName, "tasks.db");
                if (path.Contains(';')) throw new InvalidDataException();
                var scenario = new BridgeScenario(path, recovery);
                foreach (var sequence in scenario.RequestSteps)
                {
                    step = sequence;
                    var request = ReadRequest(input, step);
                    var response = await scenario.ProcessAsync(step, request, credentials);
                    output.WriteLine(response switch
                    {
                        { StatusCode: 204, Body: null, Signature: null } when request.MessageType == "ack" => "204",
                        { StatusCode: 200, Body: not null, Signature: not null } when request.MessageType == "poll_request" =>
                            $"{response.Signature}\t{Convert.ToBase64String(response.Body)}",
                        _ => throw new InvalidDataException()
                    });
                }
            }
            finally
            {
                SqliteConnection.ClearAllPools();
                directory.Delete(recursive: true);
            }
            return 0;
        }
        catch (Exception error)
        {
            Console.Error.WriteLine($"BridgePeer failed at step {step} ({error.GetType().Name}).");
            return 1;
        }
    }

    private static BridgeMessage ReadRequest(TextReader input, int step)
    {
        var line = input.ReadLine() ?? throw new EndOfStreamException();
        const int signatureLength = 43;
        const int maxEncodedBody = (64 * 1024 + 2) / 3 * 4;
        if (line.IndexOf('\t') != signatureLength || line.Length > signatureLength + 1 + maxEncodedBody)
            throw new InvalidDataException();
        var encoded = line[(signatureLength + 1)..];
        var body = Convert.FromBase64String(encoded);
        if (Convert.ToBase64String(body) != encoded) throw new InvalidDataException();
        var result = ProtocolV1MessageVerifier.Verify(body, line[..signatureLength], Secret, PairId, "phone_to_pc");
        if (!result.IsValid || result.Message is not { } message || message.Sequence != (ulong)step)
            throw new InvalidDataException();
        return message;
    }
}
