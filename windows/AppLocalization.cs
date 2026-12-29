using System.Windows;

namespace Covenant;

internal static class AppLocalization
{
    private static readonly string[] Keys = ["Planning", "Work", "Health", "Personal", "Study"];
    private static readonly IReadOnlyDictionary<string, string> English = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["ProductName"] = "The Covenant", ["WindowTitle"] = "The Covenant",
        ["Description"] = "Plan the work that matters, keep a clear history, and prepare tomorrow before the day starts.",
        ["LanguageButton"] = "العربية", ["AddHeading"] = "Add a task", ["TaskTitlePlaceholder"] = "Task name",
        ["Required"] = "Required", ["AddTask"] = "Add", ["AddSubtask"] = "Add subtask", ["TaskListHeading"] = "Tasks", ["SearchTasks"] = "Search tasks",
        ["DeleteTask"] = "Delete selected", ["TaskHint"] = "Tick Plan to include a top-level task tomorrow; required tasks count toward the 1–5 limit. Select a task and use Add subtask to add a step.",
        ["Tomorrow"] = "Tomorrow", ["TomorrowDescription"] = "Choose required tasks first, add optional tasks when useful, then freeze the plan before the day begins.",
        ["SavePlan"] = "Save plan", ["FreezePlan"] = "Freeze plan", ["History"] = "History", ["SearchHistory"] = "Search history",
        ["Plan"] = "Plan", ["Done"] = "Done", ["TaskTitle"] = "Task", ["Category"] = "Category",
        ["TodayStatus"] = "Today: {0} of {1} completed", ["PlanCount"] = "{0} planned", ["RequiredCount"] = "Required tomorrow: {0} / 5", ["Frozen"] = "Tomorrow is frozen", ["FrozenWithoutSyncSnapshot"] = "Legacy frozen plan — no sync snapshot is available",
        ["TaskTitleRequired"] = "Enter a task name first.", ["TaskAdded"] = "Task added.", ["SubtaskAdded"] = "Subtask added.", ["TaskDeleted"] = "Task deleted.", ["PlanSaved"] = "Tomorrow’s plan was saved.", ["SelectTask"] = "Select a task first.", ["SelectParentTask"] = "Select a task to add a subtask.", ["CompleteSubtasksFirst"] = "Complete the subtasks before completing this task.",
        ["PlanFrozen"] = "Tomorrow’s plan is frozen and cannot be changed.", ["PlanFreezeFailed"] = "The plan could not be frozen. Check the saved plan and time-zone settings.", ["RequiredLimit"] = "Tomorrow can include at most five required tasks.", ["RequiredRange"] = "Freeze requires between one and five required tasks.",
        ["Open"] = "Open", ["Completed"] = "Completed", ["Optional"] = "Optional",
        ["Category.Planning"] = "Planning", ["Category.Work"] = "Work", ["Category.Health"] = "Health", ["Category.Personal"] = "Personal", ["Category.Study"] = "Study",
        ["OpenWindow"] = "Open window", ["QuickEntry"] = "Quick entry", ["StartWithWindows"] = "Start with Windows", ["QuickEntryShortcutUnavailable"] = "Ctrl+Shift+Space is already used by another app.", ["StartupSettingSaved"] = "Startup preference saved.", ["StartupSettingFailed"] = "Could not update the startup preference.", ["ExitApplication"] = "Exit"
    };
    private static readonly IReadOnlyDictionary<string, string> Arabic = new Dictionary<string, string>(StringComparer.Ordinal)
    {
        ["ProductName"] = "العهد", ["WindowTitle"] = "العهد",
        ["Description"] = "خطط لما يهمك، واحتفظ بسجل واضح، وجهّز الغد قبل أن يبدأ اليوم.",
        ["LanguageButton"] = "English", ["AddHeading"] = "إضافة مهمة", ["TaskTitlePlaceholder"] = "اسم المهمة",
        ["Required"] = "مطلوبة", ["AddTask"] = "إضافة", ["AddSubtask"] = "إضافة مهمة فرعية", ["TaskListHeading"] = "المهام", ["SearchTasks"] = "بحث في المهام",
        ["DeleteTask"] = "حذف المحددة", ["TaskHint"] = "فعّل «الخطة» لإدراج المهمة الرئيسية في الغد؛ وتدخل المطلوبة ضمن حد 1–5. اختر مهمة ثم أضف خطوة فرعية.",
        ["Tomorrow"] = "الغد", ["TomorrowDescription"] = "اختر المهام المطلوبة أولًا، وأضف الاختيارية عند الحاجة، ثم جمّد الخطة قبل بدء اليوم.",
        ["SavePlan"] = "حفظ الخطة", ["FreezePlan"] = "تجميد الخطة", ["History"] = "السجل", ["SearchHistory"] = "بحث في السجل",
        ["Plan"] = "الخطة", ["Done"] = "تم", ["TaskTitle"] = "المهمة", ["Category"] = "التصنيف",
        ["TodayStatus"] = "اليوم: أُنجز {0} من {1}", ["PlanCount"] = "{0} في الخطة", ["RequiredCount"] = "المطلوبة للغد: {0} / 5", ["Frozen"] = "خطة الغد مجمّدة", ["FrozenWithoutSyncSnapshot"] = "خطة قديمة مجمّدة، ولا تملك لقطة للمزامنة",
        ["TaskTitleRequired"] = "اكتب اسم المهمة أولًا.", ["TaskAdded"] = "أُضيفت المهمة.", ["SubtaskAdded"] = "أُضيفت المهمة الفرعية.", ["TaskDeleted"] = "حُذفت المهمة.", ["PlanSaved"] = "حُفظت خطة الغد.", ["SelectTask"] = "اختر مهمة أولًا.", ["SelectParentTask"] = "اختر مهمة لإضافة مهمة فرعية إليها.", ["CompleteSubtasksFirst"] = "أكمل المهام الفرعية قبل إكمال هذه المهمة.",
        ["PlanFrozen"] = "خطة الغد مجمّدة ولا يمكن تغييرها.", ["PlanFreezeFailed"] = "تعذّر تجميد الخطة. تحقّق من الخطة المحفوظة والمنطقة الزمنية.", ["RequiredLimit"] = "يمكن أن تتضمن خطة الغد خمس مهام مطلوبة كحد أقصى.", ["RequiredRange"] = "يتطلب التجميد من مهمة مطلوبة واحدة إلى خمس.",
        ["Open"] = "مفتوحة", ["Completed"] = "مكتملة", ["Optional"] = "اختيارية",
        ["Category.Planning"] = "التخطيط", ["Category.Work"] = "العمل", ["Category.Health"] = "الصحة", ["Category.Personal"] = "شخصية", ["Category.Study"] = "الدراسة",
        ["OpenWindow"] = "فتح النافذة", ["QuickEntry"] = "إضافة سريعة", ["StartWithWindows"] = "التشغيل مع Windows", ["QuickEntryShortcutUnavailable"] = "الاختصار Ctrl+Shift+Space مستخدم في تطبيق آخر.", ["StartupSettingSaved"] = "حُفظ تفضيل بدء التشغيل.", ["StartupSettingFailed"] = "تعذر تحديث تفضيل بدء التشغيل.", ["ExitApplication"] = "خروج"
    };
    private static IReadOnlyDictionary<string, string> _strings = English;
    internal static bool IsRightToLeft { get; private set; }
    internal static string ProductName => Get("ProductName"); internal static string WindowTitle => Get("WindowTitle"); internal static string Description => Get("Description");
    internal static string LanguageButton => Get("LanguageButton"); internal static string AddHeading => Get("AddHeading"); internal static string TaskTitlePlaceholder => Get("TaskTitlePlaceholder"); internal static string Required => Get("Required"); internal static string AddTask => Get("AddTask"); internal static string AddSubtask => Get("AddSubtask"); internal static string TaskListHeading => Get("TaskListHeading"); internal static string SearchTasks => Get("SearchTasks"); internal static string DeleteTask => Get("DeleteTask"); internal static string TaskHint => Get("TaskHint"); internal static string Tomorrow => Get("Tomorrow"); internal static string TomorrowDescription => Get("TomorrowDescription"); internal static string SavePlan => Get("SavePlan"); internal static string FreezePlan => Get("FreezePlan"); internal static string History => Get("History"); internal static string SearchHistory => Get("SearchHistory"); internal static string Plan => Get("Plan"); internal static string Done => Get("Done"); internal static string TaskTitle => Get("TaskTitle"); internal static string Category => Get("Category"); internal static string TaskTitleRequired => Get("TaskTitleRequired"); internal static string TaskAdded => Get("TaskAdded"); internal static string SubtaskAdded => Get("SubtaskAdded"); internal static string TaskDeleted => Get("TaskDeleted"); internal static string PlanSaved => Get("PlanSaved"); internal static string SelectTask => Get("SelectTask"); internal static string SelectParentTask => Get("SelectParentTask"); internal static string CompleteSubtasksFirst => Get("CompleteSubtasksFirst"); internal static string PlanFrozen => Get("PlanFrozen"); internal static string PlanFreezeFailed => Get("PlanFreezeFailed"); internal static string RequiredLimit => Get("RequiredLimit"); internal static string RequiredRange => Get("RequiredRange"); internal static string Open => Get("Open"); internal static string Completed => Get("Completed"); internal static string Optional => Get("Optional");
    internal static string TodayStatus => Get("TodayStatus"); internal static string PlanCount => Get("PlanCount"); internal static string RequiredCount => Get("RequiredCount"); internal static string Frozen => Get("Frozen"); internal static string FrozenWithoutSyncSnapshot => Get("FrozenWithoutSyncSnapshot");
    internal static string Settings => L("Settings", "الإعدادات");
    internal static string SettingsDescription => L("Language, appearance, pairing, and startup in one place.", "اللغة والمظهر والاقتران وبدء التشغيل في مكان واحد.");
    internal static string LanguageSetting => L("Language", "اللغة");
    internal static string ArabicLanguage => L("Arabic", "العربية");
    internal static string EnglishLanguage => L("English", "الإنجليزية");
    internal static string AppearanceSetting => L("Appearance", "المظهر");
    internal static string FollowSystem => L("Follow system", "اتباع النظام");
    internal static string LightAppearance => L("Light", "فاتح");
    internal static string DarkAppearance => L("Dark", "داكن");
    internal static string PairingSettings => L("Phone and sync", "الهاتف والمزامنة");
    internal static string StartupDescription => L("Start Covenant automatically when you sign in to Windows.", "تشغيل العهد تلقائيًا عند تسجيل الدخول إلى Windows.");
    internal static string PreferencesSaved => L("Preferences saved.", "حُفظت التفضيلات.");
    internal static string PreferencesSaveFailed => L("Preferences could not be saved. Check access to your local app data folder.", "تعذّر حفظ التفضيلات. تحقّق من إمكانية الوصول إلى مجلد بيانات التطبيق المحلي.");
    internal static string OpenWindow => Get("OpenWindow"); internal static string QuickEntry => Get("QuickEntry"); internal static string StartWithWindows => Get("StartWithWindows"); internal static string QuickEntryShortcutUnavailable => Get("QuickEntryShortcutUnavailable"); internal static string StartupSettingSaved => Get("StartupSettingSaved"); internal static string StartupSettingFailed => Get("StartupSettingFailed"); internal static string ExitApplication => Get("ExitApplication");
    internal static string PairPhone => L("Pair phone", "اقتران الهاتف");
    internal static string PairingInstructions => L(
        "Select the Windows address on the same private network as the phone. Allow inbound TCP 55382 on the private profile from the local subnet only. Keep the QR code private.",
        "اختر عنوان Windows على الشبكة الخاصة التي يتصل بها الهاتف. اسمح باتصالات TCP الواردة على المنفذ 55382 من الشبكة الفرعية المحلية فقط ضمن ملف تعريف الشبكة الخاصة. احتفظ بسرية الرمز.");
    internal static string ShowPairingCode => L("Show a new QR code", "عرض رمز QR جديد");
    internal static string NoPairingAddresses => L("No private IPv4 address is available. Connect this PC to your local network and reopen this window.", "لا يتوفر عنوان IPv4 خاص. صِل الحاسوب بالشبكة المحلية ثم أعد فتح النافذة.");
    internal static string PairingStarting => L("Starting the local HTTPS listener…", "جارٍ تشغيل مستمع HTTPS المحلي…");
    internal static string PairingUnavailable => L("Could not start pairing. Check your private network and the listener port, then try again.", "تعذّر بدء الاقتران. تحقّق من الشبكة الخاصة ومنفذ المستمع ثم أعد المحاولة.");
    internal static string PairingExpired => L("The code expired. Show a new code to try again.", "انتهت صلاحية الرمز. اعرض رمزًا جديدًا لإعادة المحاولة.");
    internal static string PhonePaired => L("Phone paired ✓", "تم اقتران الهاتف ✓");
    internal static string PairingRemaining => L("Scan with the phone. The code expires in {0} seconds.", "امسح الرمز بالهاتف. تنتهي صلاحيته خلال {0} ثانية.");
    internal static string NoTodayCommitment => L("No frozen plan for today", "لا توجد خطة مجمّدة لليوم");
    internal static string CommitmentWaiting => L("Waiting for phone…", "بانتظار الهاتف…");
    internal static string CommitmentDelivered => L("Delivered ✓", "تم التسليم ✓");
    internal static string CommitmentUnavailable => L("Delivery status unavailable", "حالة التسليم غير متاحة");
    private static string L(string english, string arabic) => IsRightToLeft ? arabic : english;
    internal static IReadOnlyList<string> Categories => Keys.Select(CategoryName).ToArray(); internal static IReadOnlyList<string> CategoryKeys => Keys;
    internal static void Initialize() => SetLanguage("ar");
    internal static void SetLanguage(string language) { IsRightToLeft = language.Equals("ar", StringComparison.OrdinalIgnoreCase); _strings = IsRightToLeft ? Arabic : English; }
    internal static void ApplyTo(FrameworkElement element) => element.FlowDirection = IsRightToLeft ? System.Windows.FlowDirection.RightToLeft : System.Windows.FlowDirection.LeftToRight;
    internal static string CategoryName(string key) => Get($"Category.{key}");
    internal static string CategoryKey(string localized) => Keys.FirstOrDefault(k => string.Equals(CategoryName(k), localized, StringComparison.CurrentCultureIgnoreCase)) ?? localized;
    private static string Get(string key) => _strings.TryGetValue(key, out var value) ? value : key;
}
