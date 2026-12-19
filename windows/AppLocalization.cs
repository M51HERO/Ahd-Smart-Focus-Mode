using System.Windows;

namespace Covenant;

internal static class AppLocalization
{
    private static readonly IReadOnlyDictionary<string, string> English =
        new Dictionary<string, string>(StringComparer.Ordinal)
        {
            ["ProductName"] = "The Covenant",
            ["WindowTitle"] = "The Covenant",
            ["Description"] = "The Covenant is a local Windows companion for Smart Focus Mode.",
            ["ReachabilityHeading"] = "Private LAN reachability check",
            ["ReachabilityDescription"] = "Select an active Wi-Fi or Ethernet interface with an RFC1918 IPv4 address. The Windows network profile must be Private. The listener returns only M0-OK on TCP port 55381.",
            ["Refresh"] = "Refresh",
            ["StartListener"] = "Start test listener",
            ["StopListener"] = "Stop",
            ["RecordHeading"] = "Record during the 90-minute test",
            ["RecordWindows"] = "Windows version and ESU status",
            ["RecordFirewall"] = "Private network and local firewall rule",
            ["RecordHost"] = "DHCP reservation or stable host name",
            ["RecordEvents"] = "App launch, close, reboot, and event observations",
            ["OpenWindow"] = "Open window",
            ["ExitApplication"] = "Exit",
            ["ListenerStopped"] = "Listener stopped."
        };

    private static readonly IReadOnlyDictionary<string, string> Arabic =
        new Dictionary<string, string>(StringComparer.Ordinal)
        {
            ["ProductName"] = "العهد",
            ["WindowTitle"] = "العهد",
            ["Description"] = "العهد رفيق Windows محلي لوضع التركيز الذكي.",
            ["ReachabilityHeading"] = "فحص الوصول إلى الشبكة المحلية الخاصة",
            ["ReachabilityDescription"] = "اختر واجهة Wi-Fi أو Ethernet نشطة بعنوان IPv4 خاص. يجب أن يكون ملف تعريف شبكة Windows خاصًا. يعيد المستمع M0-OK فقط على المنفذ 55381.",
            ["Refresh"] = "تحديث",
            ["StartListener"] = "بدء مستمع الاختبار",
            ["StopListener"] = "إيقاف",
            ["RecordHeading"] = "سجّل أثناء اختبار التسعين دقيقة",
            ["RecordWindows"] = "إصدار Windows وحالة ESU",
            ["RecordFirewall"] = "الشبكة الخاصة وقاعدة الجدار الناري المحلية",
            ["RecordHost"] = "حجز DHCP أو اسم مضيف ثابت",
            ["RecordEvents"] = "تشغيل التطبيق وإغلاقه وإعادة التشغيل والملاحظات",
            ["OpenWindow"] = "فتح النافذة",
            ["ExitApplication"] = "خروج",
            ["ListenerStopped"] = "المستمع متوقف."
        };

    private static IReadOnlyDictionary<string, string> _strings = English;

    internal static string ProductName => Get("ProductName");
    internal static string WindowTitle => Get("WindowTitle");
    internal static string Description => Get("Description");
    internal static string ReachabilityHeading => Get("ReachabilityHeading");
    internal static string ReachabilityDescription => Get("ReachabilityDescription");
    internal static string Refresh => Get("Refresh");
    internal static string StartListener => Get("StartListener");
    internal static string StopListener => Get("StopListener");
    internal static string RecordHeading => Get("RecordHeading");
    internal static string RecordWindows => Get("RecordWindows");
    internal static string RecordFirewall => Get("RecordFirewall");
    internal static string RecordHost => Get("RecordHost");
    internal static string RecordEvents => Get("RecordEvents");
    internal static string OpenWindow => Get("OpenWindow");
    internal static string ExitApplication => Get("ExitApplication");
    internal static string ListenerStopped => Get("ListenerStopped");

    internal static bool IsRightToLeft { get; private set; }

    internal static void Initialize()
    {
        SetLanguage("ar");
    }

    internal static void SetLanguage(string language)
    {
        if (language.Equals("ar", StringComparison.OrdinalIgnoreCase))
        {
            _strings = Arabic;
            IsRightToLeft = true;
        }
        else
        {
            _strings = English;
            IsRightToLeft = false;
        }
    }

    internal static void ApplyTo(FrameworkElement element)
    {
        element.FlowDirection = IsRightToLeft ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
    }

    private static string Get(string key) => _strings.TryGetValue(key, out var value) ? value : key;
}
