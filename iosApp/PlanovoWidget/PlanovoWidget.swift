import AppIntents
import SwiftUI
import WidgetKit

// Виджеты Planovo на iPhone (шаг 12.6) — листки тетради, как на Android: бумага в клетку с красной линией полей,
// суммы моноширинным, «+» чернилами. Бюджет виджет не считает — приложение кладёт готовый снимок в общую папку
// (App Group): на сегодня и на завтра. Квадратик «прошло» (iOS 17) отмечает сразу на виджете и оставляет просьбу
// приложению: оно внесёт отметку в базу при следующем открытии.

// MARK: - Общая папка и снимок

enum Shared {
    static let group = "group.com.akenory.planovo"
    static var dir: URL? { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) }
    static var snapshotURL: URL? { dir?.appendingPathComponent("widget.json") }
    static var marksURL: URL? { dir?.appendingPathComponent("marks.json") }
}

struct Snapshot: Codable {
    var version: Int
    var days: [Day]

    static func load() -> Snapshot? {
        guard let url = Shared.snapshotURL, let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(Snapshot.self, from: data)
    }

    func save() {
        guard let url = Shared.snapshotURL, let data = try? JSONEncoder().encode(self) else { return }
        try? data.write(to: url, options: .atomic)
    }
}

/// Один день виджета — суммы уже строками (как на Android-виджете), для VoiceOver — словами.
struct Day: Codable {
    var date: String
    var hide: Bool
    var balance: String
    var balanceSpoken: String
    var balanceZone: String
    var monthEndLabel: String
    var monthEnd: String
    var monthEndSpoken: String
    var monthEndZone: String
    var bottom: String
    var bottomSpoken: String
    var bottomDate: String
    var bottomDay: String
    var bottomZone: String
    /// «трудный день» (ниже минимума) или «самый низкий»; нет в снимках до этапа 15а.
    var bottomWord: String?
    /// Сумма на день: «на день 2 150 · до дохода 11 дн»; пусто — нет раздела повседневных трат.
    var daily: String?
    var dailySpoken: String?
    /// Сегодня потрачено больше суммы на день — строка оранжевым.
    var dailyWarn: Bool?
    var upcoming: [Line]
    var today: [Op]
    var chart: [Int64?]
    var limit: Int64

    var lowWord: String { bottomWord ?? "самый низкий" }

    /// Начало дня [date] по часам телефона.
    var start: Date? {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.timeZone = .current
        f.dateFormat = "yyyy-MM-dd"
        return f.date(from: date)
    }
}

/// Ближайшая крупная: дата на полях, что и сколько.
struct Line: Codable, Hashable {
    var day: String
    var date: String
    var title: String
    var amount: String
    var spoken: String
    var income: Bool
}

/// Сегодняшняя операция с квадратиком «прошло».
struct Op: Codable, Hashable {
    var ref: String
    var title: String
    var amount: String
    var spoken: String
    var income: Bool
    var done: Bool
    /// Начатый бюджет недели: потратили остаток или нет, касанием не ответить — квадратик открывает Planovo.
    /// Нет в снимках до этапа 25.
    var running: Bool?
}

/// Просьба приложению: отметить операцию [ref] — «прошло» ([done]) или обратно в план.
struct Mark: Codable {
    var ref: String
    var done: Bool
}

enum Marks {
    static func add(ref: String, done: Bool) {
        guard let url = Shared.marksURL else { return }
        var list = (try? JSONDecoder().decode([Mark].self, from: Data(contentsOf: url))) ?? []
        list.removeAll { $0.ref == ref }
        list.append(Mark(ref: ref, done: done))
        if let data = try? JSONEncoder().encode(list) { try? data.write(to: url, options: .atomic) }
    }
}

// MARK: - «Прошло» из виджета

/// Квадратик на виджете: ставит то, что видел человек (пустой — «прошло», с галочкой — обратно в план).
struct MarkDoneIntent: AppIntent {
    static var title: LocalizedStringResource = "Прошло"
    static var isDiscoverable: Bool = false

    @Parameter(title: "Операция") var ref: String
    @Parameter(title: "Было отмечено") var shownDone: Bool

    init() {}

    init(ref: String, shownDone: Bool) {
        self.ref = ref
        self.shownDone = shownDone
    }

    func perform() async throws -> some IntentResult {
        let target = !shownDone
        Marks.add(ref: ref, done: target)
        if var snapshot = Snapshot.load() {
            for i in snapshot.days.indices {
                for j in snapshot.days[i].today.indices where snapshot.days[i].today[j].ref == ref {
                    snapshot.days[i].today[j].done = target
                }
            }
            snapshot.save()
        }
        return .result()
    }
}

// MARK: - Расписание

struct PlanovoEntry: TimelineEntry {
    let date: Date
    let day: Day?
}

struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> PlanovoEntry { PlanovoEntry(date: .now, day: .sample) }

    func getSnapshot(in context: Context, completion: @escaping (PlanovoEntry) -> Void) {
        completion(entries().first ?? PlanovoEntry(date: .now, day: context.isPreview ? .sample : nil))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<PlanovoEntry>) -> Void) {
        let list = entries()
        let calendar = Calendar.current
        // Следующая полночь после последнего дня снимка; снимок кончился — раз в час (вдруг Planovo откроют).
        let last = list.last.map { calendar.startOfDay(for: $0.date) } ?? calendar.startOfDay(for: .now)
        let next = calendar.date(byAdding: .day, value: 1, to: last) ?? .now.addingTimeInterval(3600)
        completion(Timeline(entries: list.isEmpty ? [PlanovoEntry(date: .now, day: nil)] : list, policy: .after(next)))
    }

    /// Дни снимка, начиная с сегодня: сегодняшний — сразу, завтрашний — с полуночи.
    private func entries() -> [PlanovoEntry] {
        guard let snapshot = Snapshot.load() else { return [] }
        let today = Calendar.current.startOfDay(for: .now)
        return snapshot.days.compactMap { day in
            guard let start = day.start, start >= today else { return nil }
            return PlanovoEntry(date: start == today ? .now : start, day: day)
        }
    }
}

// MARK: - Цвета «Тетради» (как в приложении)

struct Palette {
    let paper, grid, margin, ink, text, pencil, good, warning, critical: Color

    static func of(_ scheme: ColorScheme) -> Palette { scheme == .dark ? dark : light }

    static let light = Palette(
        paper: Color(hex: 0xFCFCFA), grid: Color(hex: 0xDCE6F4), margin: Color(hex: 0xE9A3A3), ink: Color(hex: 0x1D3C8F),
        text: Color(hex: 0x1F2430), pencil: Color(hex: 0x5D6475), good: Color(hex: 0x217A44), warning: Color(hex: 0xA65300),
        critical: Color(hex: 0xBA2B2A)
    )
    static let dark = Palette(
        paper: Color(hex: 0x13161D), grid: Color(hex: 0x1F2633), margin: Color(hex: 0x5A2E33), ink: Color(hex: 0x8FB0FF),
        text: Color(hex: 0xE6E8EE), pencil: Color(hex: 0xA0A7B5), good: Color(hex: 0x6CD39A), warning: Color(hex: 0xFFB25C),
        critical: Color(hex: 0xFF7A70)
    )

    /// Зона суммы: не ниже минимума — зелёный, ниже минимума — оранжевый, ниже «минус лимит» — красный.
    func zone(_ name: String) -> Color {
        switch name {
        case "minimum": return warning
        case "limit": return critical
        default: return good
        }
    }
}

extension Color {
    init(hex: UInt32) {
        self.init(
            red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255
        )
    }
}

func mono(_ size: CGFloat, bold: Bool = true) -> Font { .system(size: size, weight: bold ? .bold : .regular, design: .monospaced) }

// MARK: - Лист тетради

/// Бумага в клетку и красная линия полей на [margin] от левого края.
struct Paper: View {
    let margin: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        Canvas { ctx, size in
            ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(c.paper))
            var grid = Path()
            let step: CGFloat = 13
            var x: CGFloat = step
            while x < size.width { grid.move(to: CGPoint(x: x, y: 0)); grid.addLine(to: CGPoint(x: x, y: size.height)); x += step }
            var y: CGFloat = step
            while y < size.height { grid.move(to: CGPoint(x: 0, y: y)); grid.addLine(to: CGPoint(x: size.width, y: y)); y += step }
            ctx.stroke(grid, with: .color(c.grid), lineWidth: 0.6)
            var line = Path()
            line.move(to: CGPoint(x: margin, y: 0))
            line.addLine(to: CGPoint(x: margin, y: size.height))
            ctx.stroke(line, with: .color(c.margin), lineWidth: 1.2)
        }
    }
}

/// Волнистая черта пером под суммой.
struct Wave: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        let w = rect.width, mid = rect.midY, amp = rect.height / 2
        p.move(to: CGPoint(x: 0, y: mid))
        p.addCurve(
            to: CGPoint(x: w * 0.55, y: mid),
            control1: CGPoint(x: w * 0.2, y: mid - amp), control2: CGPoint(x: w * 0.35, y: mid + amp)
        )
        p.addCurve(
            to: CGPoint(x: w, y: mid - amp * 0.3),
            control1: CGPoint(x: w * 0.75, y: mid - amp * 0.8), control2: CGPoint(x: w * 0.9, y: mid - amp * 0.6)
        )
        return p
    }
}

/// Остаток на полгода: линия чернилами, пунктир — «минус лимит».
struct Chart: View {
    let values: [Int64?]
    let limit: Int64
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        Canvas { ctx, size in
            let known = values.compactMap { $0 }
            guard known.count > 1 else { return }
            let lo = min(known.min() ?? 0, limit), hi = max(known.max() ?? 0, 0)
            let span = max(Double(hi - lo), 1)
            func y(_ v: Int64) -> CGFloat { size.height * CGFloat(Double(hi - v) / span) }
            func x(_ i: Int) -> CGFloat { size.width * CGFloat(i) / CGFloat(max(values.count - 1, 1)) }
            var limitLine = Path()
            limitLine.move(to: CGPoint(x: 0, y: y(limit)))
            limitLine.addLine(to: CGPoint(x: size.width, y: y(limit)))
            ctx.stroke(limitLine, with: .color(c.critical.opacity(0.7)), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
            var zero = Path()
            zero.move(to: CGPoint(x: 0, y: y(0)))
            zero.addLine(to: CGPoint(x: size.width, y: y(0)))
            ctx.stroke(zero, with: .color(c.pencil.opacity(0.5)), lineWidth: 0.6)
            var line = Path()
            var started = false
            for (i, v) in values.enumerated() {
                guard let v else { continue }
                let point = CGPoint(x: x(i), y: y(v))
                if started { line.addLine(to: point) } else { line.move(to: point); started = true }
            }
            ctx.stroke(line, with: .color(c.ink), style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
        }
    }
}

// MARK: - Виджеты

/// «+» — быстрое добавление в приложении.
struct PlusButton: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        Link(destination: URL(string: "planovo://open?to=quick_add")!) {
            ZStack {
                Circle().stroke(c.ink, lineWidth: 1.6).frame(width: 34, height: 34)
                Text("+").font(.system(size: 22, weight: .bold)).foregroundStyle(c.ink)
            }
            .frame(width: 44, height: 44)
        }
        .accessibilityLabel("Добавить операцию")
    }
}

/// На картах — полностью, с волной в цвете зоны.
struct Balance: View {
    let day: Day
    let size: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        VStack(alignment: .leading, spacing: 1) {
            Text("На картах").font(.system(size: 11)).foregroundStyle(c.pencil).lineLimit(1)
            Text(day.balance).font(mono(size)).foregroundStyle(c.zone(day.balanceZone)).lineLimit(1).minimumScaleFactor(0.5)
            Wave().stroke(c.zone(day.balanceZone), style: StrokeStyle(lineWidth: 2, lineCap: .round)).frame(width: 90, height: 6)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("На картах: \(day.balanceSpoken)")
    }
}

/// Сумма на день (этап 15а): «на день 2 150 · до дохода 11 дн»; касание — главная.
struct DailyLine: View {
    let day: Day
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        if let text = day.daily, !text.isEmpty {
            Link(destination: URL(string: "planovo://open?to=home")!) {
                Text(text).font(.system(size: 12)).lineLimit(1)
                    .foregroundStyle(day.dailyWarn == true ? c.zone("minimum") : c.text)
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(day.dailySpoken ?? text)
        }
    }
}

/// «трудный день −12 тыс · 16 окт» и «конец окт −4 тыс».
struct Totals: View {
    let day: Day
    let showMonth: Bool
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        HStack(spacing: 4) {
            Text(day.lowWord).foregroundStyle(c.pencil)
            Text(day.bottom).font(mono(12)).foregroundStyle(c.zone(day.bottomZone))
            if !day.bottomDate.isEmpty { Text("· \(day.bottomDate)").foregroundStyle(c.pencil) }
            if showMonth {
                Spacer(minLength: 6)
                Text(day.monthEndLabel).foregroundStyle(c.pencil)
                Text(day.monthEnd).font(mono(12)).foregroundStyle(c.zone(day.monthEndZone))
            }
        }
        .font(.system(size: 12))
        .lineLimit(1)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "\(day.lowWord.capitalized): \(day.bottomSpoken)\(day.bottomDate.isEmpty ? "" : ", \(day.bottomDate)")" +
                (showMonth ? ". \(day.monthEndLabel.capitalized): \(day.monthEndSpoken)" : "")
        )
    }
}

/// Ближайшая крупная: дата на полях, название, сумма (доход — зелёным, расходы красным не красим).
struct UpcomingRow: View {
    let line: Line
    let showDate: Bool
    let margin: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        Link(destination: URL(string: "planovo://open?to=feed:\(line.day)")!) {
            HStack(spacing: 0) {
                Text(showDate ? line.date : "").font(.system(size: 11, weight: .semibold)).foregroundStyle(c.ink)
                    .frame(width: margin - 4, alignment: .trailing).padding(.trailing, 12)
                Text(line.title).font(.system(size: 13)).foregroundStyle(c.text).lineLimit(1)
                Spacer(minLength: 6)
                Text(line.amount).font(mono(12)).foregroundStyle(line.income ? c.good : c.text).lineLimit(1)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(line.date): \(line.title), \(line.spoken)")
    }
}

/// Сегодняшняя операция: квадратик «прошло» (iOS 17 — прямо в виджете), название, сумма.
struct TodayRow: View {
    let op: Op
    let day: String
    let margin: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        HStack(spacing: 0) {
            let box = Image(systemName: op.done ? "checkmark.square.fill" : "square")
                .font(.system(size: 17)).foregroundStyle(c.ink)
                .frame(width: margin, height: 28)
            if op.running == true {
                Link(destination: URL(string: "planovo://open?to=feed:\(day)")!) { box }
                    .accessibilityLabel("\(op.title): открыть Planovo — потратили остальное или нет")
            } else {
                Button(intent: MarkDoneIntent(ref: op.ref, shownDone: op.done)) { box }
                    .buttonStyle(.plain)
                    .accessibilityLabel(op.done ? "\(op.title): прошло; вернуть в план" : "\(op.title): отметить «прошло»")
            }
            Text(op.title).font(.system(size: 13)).foregroundStyle(op.done ? c.pencil : c.text).strikethrough(op.done).lineLimit(1)
                .padding(.leading, 8)
            Spacer(minLength: 6)
            Text(op.amount).font(mono(12)).foregroundStyle(op.income ? c.good : c.text).lineLimit(1)
                .accessibilityLabel(op.spoken)
        }
    }
}

struct SmallView: View {
    let day: Day
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let c = Palette.of(scheme)
        VStack(alignment: .leading, spacing: 3) {
            Balance(day: day, size: 19)
            Spacer(minLength: 2)
            HStack(spacing: 4) {
                Text(day.monthEndLabel).foregroundStyle(c.pencil)
                Spacer(minLength: 2)
                Text(day.monthEnd).font(mono(12)).foregroundStyle(c.zone(day.monthEndZone))
            }
            .font(.system(size: 12)).lineLimit(1)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(day.monthEndLabel.capitalized): \(day.monthEndSpoken)")
            HStack(spacing: 4) {
                Text(day.lowWord).foregroundStyle(c.pencil)
                Spacer(minLength: 2)
                Text(day.bottom).font(mono(12)).foregroundStyle(c.zone(day.bottomZone))
            }
            .font(.system(size: 12)).lineLimit(1)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(day.lowWord.capitalized): \(day.bottomSpoken)")
        }
        .padding(.leading, Margins.small + 8).padding(.trailing, 10).padding(.vertical, 12)
    }
}

struct MediumView: View {
    let day: Day
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Balance(day: day, size: 22)
                Spacer()
                PlusButton()
            }
            .padding(.leading, Margins.big + 10)
            DailyLine(day: day).padding(.leading, Margins.big + 10)
            Totals(day: day, showMonth: true).padding(.leading, Margins.big + 10)
            Rule()
            // Со строкой суммы на день влезает одна ближайшая.
            ForEach(Array(day.upcoming.prefix(day.daily?.isEmpty == false ? 1 : 2).enumerated()), id: \.offset) { i, line in
                UpcomingRow(line: line, showDate: i == 0 || day.upcoming[i - 1].day != line.day, margin: Margins.big)
            }
            if day.upcoming.isEmpty { NoUpcoming() }
            Spacer(minLength: 0)
        }
        .padding(.trailing, 12).padding(.top, 10).padding(.bottom, 8)
    }
}

struct LargeView: View {
    let day: Day
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top) {
                Balance(day: day, size: 24)
                Spacer()
                PlusButton()
            }
            .padding(.leading, Margins.big + 10)
            DailyLine(day: day).padding(.leading, Margins.big + 10)
            Totals(day: day, showMonth: true).padding(.leading, Margins.big + 10)
            Link(destination: URL(string: day.bottomDay.isEmpty ? "planovo://open?to=home" : "planovo://open?to=feed:\(day.bottomDay)")!) {
                Chart(values: day.chart, limit: day.limit).frame(height: 64).padding(.leading, Margins.big + 4).padding(.vertical, 4)
            }
            .accessibilityLabel("График на полгода; самый низкий остаток: \(day.bottomSpoken)")
            Rule()
            ForEach(Array(day.upcoming.prefix(3).enumerated()), id: \.offset) { i, line in
                UpcomingRow(line: line, showDate: i == 0 || day.upcoming[i - 1].day != line.day, margin: Margins.big)
            }
            if day.upcoming.isEmpty { NoUpcoming() }
            if !day.today.isEmpty {
                Rule()
                ForEach(day.today.prefix(3), id: \.ref) { op in TodayRow(op: op, day: day.date, margin: Margins.big) }
            }
            Spacer(minLength: 0)
        }
        .padding(.trailing, 12).padding(.top, 10).padding(.bottom, 8)
    }
}

/// На экране блокировки — на картах и сумма на день (нет её — трудный день), одноцветно, как требует iPhone.
struct LockView: View {
    let day: Day
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("На картах").font(.system(size: 12)).lineLimit(1)
            Text(day.balance).font(mono(17)).lineLimit(1).minimumScaleFactor(0.6)
            if let daily = day.daily, !daily.isEmpty {
                Text(daily).font(.system(size: 12)).lineLimit(1)
            } else {
                Text("\(day.lowWord) \(day.bottom)\(day.bottomDate.isEmpty ? "" : " · \(day.bottomDate)")").font(.system(size: 12)).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "На картах: \(day.balanceSpoken). " +
                ((day.daily?.isEmpty == false) ? (day.dailySpoken ?? "") : "\(day.lowWord.capitalized): \(day.bottomSpoken)")
        )
    }
}

struct Rule: View {
    @Environment(\.colorScheme) private var scheme
    var body: some View {
        Rectangle().fill(Palette.of(scheme).ink.opacity(0.45)).frame(height: 1).padding(.leading, Margins.big + 10).padding(.vertical, 3)
    }
}

struct NoUpcoming: View {
    @Environment(\.colorScheme) private var scheme
    var body: some View {
        Text("Крупных операций впереди нет").font(.system(size: 12)).foregroundStyle(Palette.of(scheme).pencil)
            .padding(.leading, Margins.big + 10)
    }
}

/// Линия полей: у маленького виджета — ближе к краю.
enum Margins {
    static let small: CGFloat = 16
    static let big: CGFloat = 34
}

struct PlanovoWidgetView: View {
    let entry: PlanovoEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        content
            .containerBackground(for: .widget) {
                if family == .accessoryRectangular {
                    Color.clear
                } else {
                    Paper(margin: family == .systemSmall ? Margins.small : Margins.big)
                }
            }
            .widgetURL(URL(string: "planovo://open?to=home"))
    }

    @ViewBuilder private var content: some View {
        if let day = entry.day {
            switch family {
            case .systemSmall: SmallView(day: day)
            case .systemMedium: MediumView(day: day)
            case .systemLarge: LargeView(day: day)
            case .accessoryRectangular: LockView(day: day)
            default: SmallView(day: day)
            }
        } else {
            Text("Откройте Planovo — здесь появятся свободные деньги")
                .font(.system(size: 12))
                .foregroundStyle(Palette.of(scheme).pencil)
                .padding(.leading, (family == .systemSmall ? Margins.small : Margins.big) + 8)
                .padding(.trailing, 10)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
    }
}

struct PlanovoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "PlanovoWidget", provider: Provider()) { entry in
            PlanovoWidgetView(entry: entry)
        }
        .configurationDisplayName("Planovo")
        .description("На картах, сумма на день, трудный день, конец месяца, ближайшие крупные и сегодняшние операции.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular])
        .contentMarginsDisabled()
    }
}

@main
struct PlanovoWidgets: WidgetBundle {
    var body: some Widget {
        PlanovoWidget()
    }
}

// MARK: - Пример для галереи виджетов

extension Day {
    static let sample = Day(
        date: "2026-10-15", hide: false,
        balance: "48 300 ₽", balanceSpoken: "сорок восемь тысяч триста рублей", balanceZone: "ok",
        monthEndLabel: "конец окт", monthEnd: "31 тыс", monthEndSpoken: "тридцать одна тысяча рублей", monthEndZone: "ok",
        bottom: "−12 тыс", bottomSpoken: "минус двенадцать тысяч рублей", bottomDate: "25 окт", bottomDay: "2026-10-25", bottomZone: "minimum",
        bottomWord: "трудный день", daily: "на день 1 200 · до дохода 5 дн", dailySpoken: "На день — тысяча двести рублей. До дохода 5 дней", dailyWarn: false,
        upcoming: [
            Line(day: "2026-10-16", date: "16.10", title: "Кредит", amount: "−20 тыс ₽", spoken: "минус двадцать тысяч рублей", income: false),
            Line(day: "2026-10-20", date: "20.10", title: "Зарплата", amount: "+50 тыс ₽", spoken: "плюс пятьдесят тысяч рублей", income: true),
        ],
        today: [Op(ref: "sample", title: "Продукты", amount: "−1 500 ₽", spoken: "минус тысяча пятьсот рублей", income: false, done: false)],
        chart: [4_830_000, 3_100_000, -1_200_000, 2_000_000, 5_000_000, 3_000_000],
        limit: -3_000_000
    )
}
