package com.liangledecha.chachacalendar;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.NumberPicker;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Duration;
import java.time.Period;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 应用主页面和界面协调中心。
 *
 * <p>本类负责组装顶部工具栏、年视图、月视图、事项列表和底部导航，
 * 接收用户操作后调用数据库、刷新列表，并把变更同步到桌面小组件。</p>
 */
public final class MainActivity extends Activity {
    private String searchName = "", searchFrom = "", searchUntil = "";
    private int searchType, searchCompleted, searchLunar;
    boolean nightApplied;
    private boolean nightResumed;
    private final Runnable nightBoundary = this::checkNightMode;
    private final android.content.BroadcastReceiver nightClock = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { checkNightMode(); }
    };
    private void checkNightMode() {
        if (!nightResumed || list == null || isFinishing() || isDestroyed()) return;
        list.removeCallbacks(nightBoundary);
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        int mode = prefs.getInt(NightMode.MODE, NightSchedule.OFF), start = NightMode.start(prefs), end = NightMode.end(prefs);
        if (NightSchedule.active(mode, start, end, now.toLocalTime()) != nightApplied && hasWindowFocus()) { recreate(); return; }
        if (mode == NightSchedule.TIMED && NightSchedule.valid(start, end))
            list.postDelayed(nightBoundary, Duration.between(now, NightSchedule.nextChange(start, end, now)).toMillis() + 1);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) checkNightMode();
    }
    private final Runnable dayRollover = this::refreshAfterDayRollover;

    private void refreshAfterDayRollover() {
        if (list == null || isFinishing() || isDestroyed()) return;
        refresh();
        list.removeCallbacks(dayRollover);
        long delay = Duration.between(java.time.ZonedDateTime.now(),
                LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault())).toMillis();
        list.postDelayed(dayRollover, Math.max(1000, delay + 1000));
    }

    @Override protected void onPause() {
        if (nightResumed) { nightResumed = false; unregisterReceiver(nightClock); }
        if (list != null) list.removeCallbacks(nightBoundary);
        if (list != null) list.removeCallbacks(dayRollover);
        super.onPause();
    }
    private boolean receivingSystemCalendar;
    private static final int REQUEST_EXPORT_BACKUP = 301, REQUEST_IMPORT_BACKUP = 302;
    /** 小组件通过此参数要求主页面直接打开“日程”页。 */
    static final String EXTRA_OPEN_AGENDA = "打开日程页";
    /** 小组件事项行通过此参数告诉主页面需要定位和查看的数据库编号。 */
    static final String EXTRA_EVENT_ID = "事项编号";
    /** 小组件加号通过此参数直接复用应用内的新建日程表单。 */
    static final String EXTRA_OPEN_CREATE = "快捷新建日程";
    /** 主内容区当前页面类型。日程和待办共用事项列表，通过额外开关区分。 */
    private enum Section { YEAR, MONTH, AGENDA }
    /** 默认低饱和护眼绿；用户可在显示设置中改为任意颜色。 */
    private static final int DEFAULT_ACCENT = Color.rgb(95, 143, 105);
    /** 当前全应用主色，供选中状态、圆形按钮和强调文字使用。 */
    private int accent = DEFAULT_ACCENT;
    /** 本地日程数据库入口。 */
    private EventStore store;
    /** 三态月历控件。 */
    private MonthCalendarView calendar;
    /** 顶部年月标题，点击后打开年月滚轮。 */
    private TextView monthTitle;
    /** 列表上方的“今天＋日期”或页面说明文字。 */
    private TextView summary;
    /** 下半区事项列表。 */
    private ListView list;
    /** 把日程对象转换为事项卡片的列表适配器。 */
    private EventAdapter adapter;
    /** 包含摘要和列表的下半区容器。 */
    private LinearLayout lowerPanel;
    /** 日程页的列表、甘特和时间密度切换栏。 */
    private LinearLayout agendaModeBar;
    private Button agendaListButton, agendaGanttButton, ganttScaleButton;
    /** 只在用户选择甘特模式时显示和绘制的轻量时间轴。 */
    private GanttView ganttView;
    /** 记录日程页当前使用列表还是甘特图；默认仍是熟悉的列表。 */
    private boolean ganttMode;
    /** 保存周数开关和示例数据初始化状态的轻量设置存储。 */
    private SharedPreferences prefs;
    /** 十二个月全年总览控件。 */
    private YearCalendarView yearCalendar;
    /** 顶部年、月两个页面切换按钮。 */
    private TextView yearTab, monthTab;
    /** 底部日历、日程、待办三个文字导航按钮。 */
    private TextView bottomCalendar, bottomAgenda, bottomTodo;
    /** 当前页面，默认进入月视图。 */
    private Section section = Section.MONTH;
    /** 为真时事项列表只显示“待办”类型。 */
    private boolean todosOnly;
    /** 正在下载的节假日年份，防止快速滑动月份时重复请求同一年。 */
    private final Set<Integer> holidayYearsLoading = new HashSet<>();
    /** 月历绘制使用的事项缓存；只在事项真正增删改时读取数据库，换月时直接复用。 */
    private List<Event> calendarEventCache = new ArrayList<>();
    /** 当前正在显示的只读详情窗口，用于阻止小组件连续点击叠加多个相同窗口。 */
    private AlertDialog detailsDialog;
    /** 当前详情窗口对应的数据库编号；负数表示没有详情窗口。 */
    private long detailsEventId = -1;
    /** 正在执行的事项强调动画；用户滚动列表时立即取消，避免动画跟随复用行。 */
    private ValueAnimator eventFlashAnimator;
    /** 最近一次小组件点击等待定位的事项编号，用于丢弃尚未执行的旧点击任务。 */
    private long pendingWidgetEventId = -1;
    /** 当前新建或编辑窗口；更新提示必须等它关闭，避免两个窗口叠在一起。 */
    private AlertDialog eventFormDialog;
    /** 当前“关于”窗口；异步得到最新版后直接更新这里的文字。 */
    private AlertDialog aboutDialog;
    /** 当前版本更新提示；同一时刻只允许显示一个。 */
    private AlertDialog updateDialog;
    /** 已发现但因其他窗口占用而暂缓显示的新版本。 */
    private GitHubReleaseChecker.Release pendingRelease;
    /** 防止快速切换前后台时并发发出相同版本请求。 */
    private boolean checkingRelease;
    /** 自动检查尚未结束时新打开的“关于”版本文字，待同一次请求完成后统一更新。 */
    private TextView waitingReleaseLabel;

    /**
     * 页面创建入口。
     * 依次初始化数据库、设置、系统栏颜色、界面和初始数据，并应用系统安全区。
     */
    @Override protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        nightApplied = NightMode.shouldBeNight(this);
        setTheme(nightApplied ? R.style.AppTheme_Night : R.style.AppTheme);
        super.onCreate(state);
        store = new EventStore(this);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        accent = prefs.getInt("theme_accent", DEFAULT_ACCENT);
        seedSamplesIfEmpty();
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(tint(accent, .04f));
        int bars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(nightApplied ? 0 : bars);
        View content = buildUi();
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(content);
        LocalReminder.rebuildAsync(this);
        if (state != null) restoreNightPage(state);
        refresh();
        openRequestedSection(getIntent());
        requestCalendarPermissionIfNeeded();
        NightMode.schedule(this);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("page_section", section.name()); state.putBoolean("page_todos", todosOnly);
        state.putBoolean("page_gantt", ganttMode); state.putString("page_date", calendar.getSelectedDate().toString());
        state.putString("page_month", calendar.getMonth().toString()); state.putString("page_mode", calendar.getMode().name());
        state.putInt("page_year", yearCalendar.getYear()); state.putInt("page_row", list.getFirstVisiblePosition());
        state.putInt("page_offset", list.getChildCount() == 0 ? 0 : list.getChildAt(0).getTop());
    }

    private void restoreNightPage(Bundle state) {
        todosOnly = state.getBoolean("page_todos"); ganttMode = state.getBoolean("page_gantt");
        calendar.setMonth(YearMonth.parse(state.getString("page_month", YearMonth.now().toString())));
        calendar.setSelectedDate(LocalDate.parse(state.getString("page_date", LocalDate.now().toString())));
        calendar.setMode(MonthCalendarView.Mode.valueOf(state.getString("page_mode", "MONTH")));
        yearCalendar.setYear(state.getInt("page_year", LocalDate.now().getYear()));
        switchSection(Section.valueOf(state.getString("page_section", "MONTH"))); updateTabStyles();
        list.post(() -> list.setSelectionFromTop(state.getInt("page_row"), state.getInt("page_offset")));
    }

    /** 应用已经打开时接收小组件的新点击，并复用当前页面切换到日程页。 */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openRequestedSection(intent);
    }

    /** 每次应用从后台进入前台时异步检查一次正式版更新。 */
    @Override protected void onStart() {
        super.onStart();
        checkForUpdates(false, null);
    }

    /** 识别小组件入口参数；普通桌面图标启动仍保持进入月历。 */
    private void openRequestedSection(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("widget_pin_id")) {
            int widgetId = intent.getIntExtra("widget_pin_id", -1);
            intent.removeExtra("widget_pin_id");
            if (CalendarWidgetProvider.mode(this, AppWidgetManager.getInstance(this), widgetId) != WidgetData.COUNTDOWN
                    || !WidgetActionToken.accepts(prefs.getString("widget_action_token", ""), intent.getStringExtra("widget_action_token"))) return;
            List<Event> items = WidgetData.countdowns(store.all(), LocalDate.now());
            if (items.isEmpty()) { Toast.makeText(this, R.string.widget_countdown_no_candidates, Toast.LENGTH_SHORT).show(); return; }
            String[] names = new String[items.size()];
            for (int i = 0; i < items.size(); i++) names[i] = items.get(i).title;
            new AlertDialog.Builder(this).setTitle(R.string.widget_countdown_choose).setItems(names, (dialog, which) -> {
                if (CalendarWidgetProvider.mode(this, AppWidgetManager.getInstance(this), widgetId) != WidgetData.COUNTDOWN) return;
                prefs.edit().putLong("widget_pin_" + widgetId, items.get(which).id).apply();
                CalendarWidgetProvider.updateAll(this, AppWidgetManager.getInstance(this), new int[]{widgetId});
            }).setNegativeButton("取消", null).show();
            return;
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_CREATE, false)) {
            // 消费入口参数，避免屏幕旋转或页面复用时重复弹出新建窗口。
            intent.removeExtra(EXTRA_OPEN_CREATE);
            showEventDialog(null);
            return;
        }
        if (!intent.getBooleanExtra(EXTRA_OPEN_AGENDA, false)) return;
        intent.removeExtra(EXTRA_OPEN_AGENDA);
        todosOnly = false;
        ganttMode = false;
        switchSection(Section.AGENDA);
        updateTabStyles();
        long eventId = intent.getLongExtra(EXTRA_EVENT_ID, -1);
        intent.removeExtra(EXTRA_EVENT_ID);
        if (eventId > 0) {
            // 同一详情仍开着时只把应用带回前台，不在其后面重复排队闪烁和弹窗。
            if (detailsDialog != null && detailsDialog.isShowing() && detailsEventId == eventId) return;
            if (detailsDialog != null && detailsDialog.isShowing()) detailsDialog.dismiss();
            pendingWidgetEventId = eventId;
            if (eventFlashAnimator != null) eventFlashAnimator.cancel();
            list.post(() -> revealWidgetEvent(eventId));
        }
    }

    /** 从其他页面返回应用时，如果正停留在待办页，再检查一次已办结事项是否刚刚过期。 */
    @Override protected void onResume() {
        super.onResume();
        android.content.IntentFilter clockFilter = new android.content.IntentFilter(Intent.ACTION_TIME_CHANGED);
        clockFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED); clockFilter.addAction(Intent.ACTION_DATE_CHANGED);
        registerReceiver(nightClock, clockFilter, Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_NOT_EXPORTED : 0);
        nightResumed = true; checkNightMode();
        if (store != null && list != null) refreshAfterDayRollover();
        if (todosOnly && list != null) list.post(this::promptNextExpiredCompletedTodo);
        if (store != null && SystemCalendarSync.hasPermission(this)
                && CalendarSyncPolicy.receives(SystemCalendarSync.mode(this)) && !receivingSystemCalendar) {
            receivingSystemCalendar = true;
            new Thread(() -> {
                try { SystemCalendarSync.receive(getApplicationContext(), store); }
                finally { runOnUiThread(() -> {
                    receivingSystemCalendar = false;
                    if (!isFinishing() && !isDestroyed()) { LocalReminder.rebuildAsync(this); refresh(); updateWidgets(); }
                }); }
            }, "接入所选系统日历").start();
        }
    }

    /**
     * 接收系统日历权限请求结果。
     * 授权后会在后台补同步全部已有事项；拒绝后仍可正常使用本地日历功能。
     */
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LocalReminder.NOTIFICATION_PERMISSION_REQUEST) {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                Toast.makeText(this, "通知权限未开启，茶茶直接提醒暂时不会显示", Toast.LENGTH_LONG).show();
            LocalReminder.rebuildAsync(this);
            return;
        }
        if (requestCode != SystemCalendarSync.PERMISSION_REQUEST) return;
        if (SystemCalendarSync.hasPermission(this)) {
            syncAllToSystem();
        } else {
            Toast.makeText(this, "未获得系统日历权限，事项会保存在茶茶日历本地，但系统日历无法提醒。", Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 使用原生控件从上到下组装完整页面。
     * 返回的根容器同时承载主内容和悬浮在底部的导航栏。
     */
    private View buildUi() {
        // 第一步：创建覆盖全屏的根容器，并设置全应用浅色背景。
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(tint(accent, .04f));
        LinearLayout page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(10), dp(16), dp(8));
        FrameLayout.LayoutParams pageParams = new FrameLayout.LayoutParams(-1, -1);
        pageParams.bottomMargin = dp(76);
        root.addView(page, pageParams);

        // 第二步：创建顶部工具栏，左侧是年月标题，右侧是更多菜单。
        LinearLayout toolbar = new LinearLayout(this); toolbar.setGravity(Gravity.CENTER_VERTICAL);
        monthTitle = text("", 25, Color.rgb(28,34,48), true);
        monthTitle.setGravity(Gravity.CENTER_VERTICAL);
        monthTitle.setOnClickListener(v -> { if (section != Section.AGENDA) showYearMonthPicker(); });
        toolbar.addView(monthTitle, new LinearLayout.LayoutParams(0, dp(54), 1));
        Button menu = smallButton("⋮"); menu.setTextSize(25); menu.setOnClickListener(this::showMenu);
        toolbar.addView(menu);
        page.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(58)));

        // 第三步：创建年、月两个顶部分页按钮。
        LinearLayout tabs = new LinearLayout(this); tabs.setGravity(Gravity.CENTER);
        yearTab = makeTab("年", Section.YEAR); monthTab = makeTab("月", Section.MONTH);
        tabs.addView(yearTab, new LinearLayout.LayoutParams(0, dp(40), 1));
        tabs.addView(monthTab, new LinearLayout.LayoutParams(0, dp(40), 1));
        page.addView(tabs);

        // 第四步：加入全年总览。默认隐藏，点击“年”后占据主要内容空间。
        yearCalendar = new YearCalendarView(this);
        yearCalendar.setAccent(accent);
        yearCalendar.setVisibility(View.GONE);
        yearCalendar.setListener(new YearCalendarView.Listener() {
            @Override public void onYearChanged(int year) { updateTitle(); }
            @Override public void onMonthSelected(YearMonth selectedMonth) {
                calendar.setMonth(selectedMonth); switchSection(Section.MONTH);
            }
        });
        page.addView(yearCalendar, new LinearLayout.LayoutParams(-1, 0, 1));

        // 第五步：加入三态月历，并把日期、状态和月份变化回调连接到页面刷新逻辑。
        calendar = new MonthCalendarView(this);
        calendar.setAccent(accent);
        calendar.setShowWeekNumbers(prefs.getBoolean("week_numbers", true));
        calendar.setShowLunarDates(prefs.getBoolean("show_lunar_dates", true));
        calendar.setListener(new MonthCalendarView.Listener() {
            @Override public void onDateSelected(LocalDate date) { if (section == Section.MONTH) updateMonthList(); updateTitle(); }
            @Override public void onModeChanged(MonthCalendarView.Mode mode) {
                lowerPanel.setVisibility(mode == MonthCalendarView.Mode.EXPANDED ? View.GONE : View.VISIBLE);
            }
            @Override public void onPeriodChanged() {
                // 换月不重新查询数据库；仅按新月份重建四十二天的日期索引。
                calendar.setEvents(calendarEventCache); refreshCalendarCulture();
                requestHolidayUpdate(calendar.getMonth().getYear(), false, false);
                if (section == Section.MONTH) updateMonthList(); updateTitle();
            }
        });
        page.addView(calendar, new LinearLayout.LayoutParams(-1, -2));

        // 第六步：创建下半区摘要和可滚动事项列表。
        lowerPanel = new LinearLayout(this); lowerPanel.setOrientation(LinearLayout.VERTICAL);
        lowerPanel.setPadding(dp(2), 0, dp(2), 0);
        summary = text("", 15, Color.rgb(38,45,62), true); summary.setGravity(Gravity.CENTER_VERTICAL);
        lowerPanel.addView(summary, new LinearLayout.LayoutParams(-1, dp(42)));
        agendaModeBar = new LinearLayout(this); agendaModeBar.setGravity(Gravity.CENTER_VERTICAL); agendaModeBar.setVisibility(View.GONE);
        agendaListButton = smallButton("列表"); agendaListButton.setOnClickListener(v -> setGanttMode(false));
        agendaGanttButton = smallButton("甘特"); agendaGanttButton.setOnClickListener(v -> setGanttMode(true));
        ganttScaleButton = smallButton("日视图"); ganttScaleButton.setOnClickListener(v -> cycleGanttScale());
        agendaModeBar.addView(agendaListButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        agendaModeBar.addView(agendaGanttButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        agendaModeBar.addView(ganttScaleButton, new LinearLayout.LayoutParams(0, dp(38), 1));
        lowerPanel.addView(agendaModeBar, new LinearLayout.LayoutParams(-1, dp(38)));
        list = new ListView(this); list.setDividerHeight(0); list.setSelector(android.R.color.transparent);
        adapter = new EventAdapter(this, new ArrayList<>(), this::toggleTodo, accent); list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> showEventDetails(adapter.getItem(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { confirmDelete(adapter.getItem(pos)); return true; });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            /** 用户开始拖动或惯性滚动时终止强调动画，防止被复用的其他事项行继续闪烁。 */
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state != SCROLL_STATE_IDLE && eventFlashAnimator != null) eventFlashAnimator.cancel();
            }
            /** 可见范围变化不需要额外工作，行编号校验由动画每一帧完成。 */
            @Override public void onScroll(AbsListView view, int first, int visible, int total) { }
        });
        lowerPanel.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        ganttView = new GanttView(this); ganttView.setAccent(accent); ganttView.setVisibility(View.GONE);
        ganttView.setListener(new GanttView.Listener() {
            @Override public void onClick(Event event) { showEventDetails(event); }
            @Override public void onLongClick(Event event) { showEventDialog(event); }
        });
        lowerPanel.addView(ganttView, new LinearLayout.LayoutParams(-1, 0, 1));
        page.addView(lowerPanel, new LinearLayout.LayoutParams(-1, 0, 1));

        // 第七步：创建悬浮底栏，五个入口使用统一间距并避让系统导航区。
        LinearLayout bottom = new LinearLayout(this); bottom.setGravity(Gravity.CENTER); bottom.setPadding(dp(8), dp(7), dp(8), dp(7));
        GradientDrawable bottomBg = new GradientDrawable(); bottomBg.setColor(NightMode.surface(this)); bottomBg.setCornerRadius(dp(24)); bottom.setBackground(bottomBg); bottom.setElevation(dp(10));
        Button today = circleButton("今"); today.setOnClickListener(v -> goToday());
        bottomCalendar = bottomItem("日历", true); bottomCalendar.setOnClickListener(v -> { todosOnly = false; switchSection(Section.MONTH); updateTabStyles(); });
        bottomAgenda = bottomItem("日程", false); bottomAgenda.setOnClickListener(v -> { todosOnly=false; switchSection(Section.AGENDA); updateTabStyles(); });
        bottomTodo = bottomItem("待办", false); bottomTodo.setOnClickListener(v -> showTodoPage());
        bottom.addView(today, bottomCircleParams());
        bottom.addView(bottomCalendar, bottomItemParams());
        bottom.addView(bottomAgenda, bottomItemParams());
        bottom.addView(bottomTodo, bottomItemParams());
        Button add = circleButton("＋"); add.setTextSize(27); add.setOnClickListener(v -> showEventDialog(null));
        bottom.addView(add, bottomCircleParams());
        FrameLayout.LayoutParams bottomParams = new FrameLayout.LayoutParams(-1, dp(68), Gravity.BOTTOM);
        bottomParams.setMargins(dp(14), 0, dp(14), dp(4)); root.addView(bottom, bottomParams);
        return root;
    }

    /** 创建一个顶部页面切换按钮，并绑定目标页面。 */
    private TextView makeTab(String label, Section target) {
        TextView tab = text(label, 15, target == Section.MONTH ? accent : Color.rgb(94,102,121), target == Section.MONTH);
        tab.setGravity(Gravity.CENTER); tab.setOnClickListener(v -> { switchSection(target); updateTabStyles(); }); return tab;
    }

    /** 创建底部文字导航按钮，并根据是否选中设置初始样式。 */
    private TextView bottomItem(String label, boolean selected) {
        TextView item = text(label, 14, selected ? accent : Color.rgb(82,89,106), selected); item.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(selected ? tint(accent, .12f) : Color.TRANSPARENT); bg.setCornerRadius(dp(18)); item.setBackground(bg); return item;
    }

    /** 创建底部“今”或加号使用的蓝色圆形按钮。 */
    private Button circleButton(String label) {
        Button button = new Button(this); button.setText(label); button.setTextSize(19); button.setTextColor(Color.WHITE); button.setGravity(Gravity.CENTER);
        button.setMinWidth(0); button.setMinimumHeight(0); button.setPadding(0,0,0,0);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(accent); bg.setShape(GradientDrawable.OVAL); button.setBackground(bg); return button;
    }

    /** 为圆形按钮生成统一尺寸和左右间距。 */
    private LinearLayout.LayoutParams bottomCircleParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48)); params.setMargins(dp(4), 0, dp(4), 0); return params;
    }

    /** 为三个文字导航生成等宽权重和统一左右间距。 */
    private LinearLayout.LayoutParams bottomItemParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1); params.setMargins(dp(4), 0, dp(4), 0); return params;
    }

    /**
     * 切换主内容页面。
     * 方法会控制年历、月历和列表的可见性，准备相应数据并播放淡入位移动画。
     */
    private void switchSection(Section target) {
        if (section == target) {
            if (target == Section.AGENDA) { replaceForAgenda(); applyAgendaMode(); updateSummary(); updateTitle(); }
            return;
        }
        section = target;
        yearCalendar.setVisibility(target == Section.YEAR ? View.VISIBLE : View.GONE);
        calendar.setVisibility(target == Section.MONTH ? View.VISIBLE : View.GONE);
        lowerPanel.setVisibility(target == Section.YEAR || (target == Section.MONTH && calendar.getMode() == MonthCalendarView.Mode.EXPANDED) ? View.GONE : View.VISIBLE);
        if (target == Section.AGENDA) {
            replaceForAgenda(); applyAgendaMode(); updateSummary();
        } else if (target == Section.MONTH) {
            applyAgendaMode(); updateMonthList();
        } else {
            applyAgendaMode();
        }
        View visible = target == Section.YEAR ? yearCalendar : target == Section.MONTH ? calendar : lowerPanel;
        visible.setAlpha(.25f); visible.setTranslationX(dp(18));
        visible.animate().alpha(1f).translationX(0).setDuration(260).start();
        updateTabStyles(); updateTitle();
    }

    /** 根据当前页面和待办筛选状态统一刷新顶部及底部按钮样式。 */
    private void updateTabStyles() {
        styleTab(yearTab, section == Section.YEAR); styleTab(monthTab, section == Section.MONTH);
        styleBottom(bottomCalendar, section != Section.AGENDA); styleBottom(bottomAgenda, section == Section.AGENDA && !todosOnly); styleBottom(bottomTodo, section == Section.AGENDA && todosOnly);
    }

    /** 设置一个顶部按钮的颜色和字重。 */
    private void styleTab(TextView tab, boolean selected) {
        tab.setTextColor(ink(selected ? accent : Color.rgb(94,102,121))); tab.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    /** 设置一个底部文字按钮的颜色、字重和圆角选中背景。 */
    private void styleBottom(TextView item, boolean selected) {
        item.setTextColor(ink(selected ? accent : Color.rgb(82,89,106))); item.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(selected ? tint(accent, .12f) : Color.TRANSPARENT); bg.setCornerRadius(dp(18)); item.setBackground(bg);
    }

    /** 根据年、月、日程或待办页面生成顶部标题。 */
    private void updateTitle() {
        if (section == Section.YEAR) monthTitle.setText(String.format(Locale.CHINA, "%d年  ▾", yearCalendar.getYear()));
        else if (section == Section.AGENDA) monthTitle.setText(todosOnly ? "待办" : "日程");
        else monthTitle.setText(String.format(Locale.CHINA, "%d年%d月  ▾", calendar.getMonth().getYear(), calendar.getMonth().getMonthValue()));
    }

    /** 在新增、修改或删除事项后重新读取数据库并刷新所有相关界面。 */
    private void refresh() {
        // 事项发生增删改时才更新缓存，避免每次左右换月都重复解析整张数据表。
        calendarEventCache = store.calendarItems(LocalDate.now());
        calendar.setEvents(calendarEventCache);
        refreshCalendarCulture();
        requestHolidayUpdate(calendar.getMonth().getYear(), false, false);
        if (section == Section.AGENDA) replaceForAgenda(); else updateMonthList();
        updateSummary();
        updateTitle();
        updateWidgets();
    }

    /** 更新列表上方的日期或当前列表类型说明。 */
    private void updateSummary() {
        LocalDate now = LocalDate.now();
        if (section == Section.AGENDA) {
            summary.setText(todosOnly ? "待办  ·  点击查看，长按删除" : "全部日程  ·  点击查看，长按删除");
            return;
        }
        LocalDate selected = calendar == null ? now : calendar.getSelectedDate();
        long difference = ChronoUnit.DAYS.between(now, selected);
        String dateText = selected.getYear() == now.getYear()
                ? String.format(Locale.CHINA, "%d月%d日", selected.getMonthValue(), selected.getDayOfMonth())
                : String.format(Locale.CHINA, "%d年%d月%d日", selected.getYear(), selected.getMonthValue(), selected.getDayOfMonth());
        LunarDateUtils.LunarDate lunar = LunarDateUtils.fromSolar(selected);
        String dateWithLunar = dateText + "  " + LunarDateUtils.format(lunar.month, lunar.day, lunar.leapMonth);
        summary.setText(difference == 0 ? "今天  " + dateWithLunar
                : difference > 0 ? difference + "天后  " + dateWithLunar : (-difference) + "天前  " + dateWithLunar);
    }

    /** 以月历选中日期为基准，严格按提前显示天数生成下半区列表。 */
    private void updateMonthList() {
        if (calendar == null || adapter == null) return;
        LocalDate anchor = calendar.getSelectedDate();
        adapter.setTodoMode(false);
        adapter.replace(store.visible(anchor, false), anchor); updateSummary();
    }

    /** 为日程页或待办页装载相应数据，列表倒计时统一以今天计算。 */
    private void replaceForAgenda() {
        boolean filtered = !searchName.isEmpty() || !searchFrom.isEmpty() || !searchUntil.isEmpty() || searchType != 0 || searchCompleted != 0 || searchLunar != 0;
        List<Event> events = filtered ? new ArrayList<>() : todosOnly ? todoEvents() : store.calendarItems(LocalDate.now());
        if (filtered) for (Event event : store.all()) if ((!todosOnly || event.supportsCompletion()) && EventSearch.matches(event, searchName, searchType, searchCompleted, searchLunar,
                searchFrom.isEmpty() ? null : LocalDate.parse(searchFrom), searchUntil.isEmpty() ? null : LocalDate.parse(searchUntil), LocalDate.now())) events.add(event);
        adapter.setTodoMode(todosOnly);
        adapter.replace(events, LocalDate.now());
        if (ganttView != null) ganttView.setItems(events, LocalDate.now());
    }

    /** 切换日程页的列表和甘特图，月历下半区始终使用原列表。 */
    private void setGanttMode(boolean enabled) { ganttMode = enabled; applyAgendaMode(); }

    /** 根据当前页面统一控制列表、甘特图和切换栏，避免两个内容层同时占用空间。 */
    private void applyAgendaMode() {
        if (agendaModeBar == null) return;
        boolean agenda = section == Section.AGENDA;
        agendaModeBar.setVisibility(agenda ? View.VISIBLE : View.GONE);
        list.setVisibility(!agenda || !ganttMode ? View.VISIBLE : View.GONE);
        ganttView.setVisibility(agenda && ganttMode ? View.VISIBLE : View.GONE);
        agendaListButton.setTextColor(ink(!ganttMode ? accent : Color.rgb(82,89,106)));
        agendaGanttButton.setTextColor(ink(ganttMode ? accent : Color.rgb(82,89,106)));
        ganttScaleButton.setVisibility(ganttMode ? View.VISIBLE : View.INVISIBLE);
    }

    /** 在日、周、月三种时间密度间循环，保留当前屏幕中心日期。 */
    private void cycleGanttScale() {
        int next = (ganttView.getScale() + 1) % 3; ganttView.setScale(next);
        ganttScaleButton.setText(next == GanttView.SCALE_DAY ? "日视图" : next == GanttView.SCALE_WEEK ? "周视图" : "月视图");
    }

    /**
     * 统一处理底栏“今”：日历回到今天，日程和待办的甘特图回到今天线，列表回到第一条。
     * 该操作保留用户当前所在的日程或待办页面，不再强制跳回日历页。
     */
    private void goToday() {
        if (section != Section.AGENDA) {
            todosOnly = false; switchSection(Section.MONTH); calendar.today(); updateTabStyles(); return;
        }
        if (ganttMode) ganttView.scrollToToday(); else list.setSelection(0);
    }

    /** 从全部事项中筛出类型为“待办”的记录。 */
    private List<Event> todoEvents() {
        ArrayList<Event> result = new ArrayList<>(); for (Event e : store.all()) if (e.supportsCompletion()) result.add(e); return result;
    }

    /** 打开待办专用列表并刷新底部选中状态。 */
    private void showTodoPage() {
        todosOnly = true; switchSection(Section.AGENDA); updateTabStyles();
        // 页面绘制完成后检查已经办结但随后到期的事项，避免与切换动画争用窗口焦点。
        list.post(this::promptNextExpiredCompletedTodo);
    }

    /**
     * 响应待办左侧选择框的变化。
     * 当天完成后保留本期并置灰；再次点击撤销，跨日后才允许下一期出现。
     */
    private void toggleTodo(Event event, LocalDate expected, boolean completed) {
        LocalDate today = LocalDate.now();
        // 重读数据库并携带所见周期，过期窗口不能完成另一周期。
        long eventId = event.id;
        Event current = store.all().stream().filter(e -> e.id == eventId).findFirst().orElse(null);
        if (current == null) return;
        android.content.ContentValues before = EventStore.values(current);
        boolean overdueBeforeCompletion = current.isOverdue();
        if (!current.setOccurrenceCompleted(expected, completed, today)) { refresh(); return; }
        event = current;
        if (!store.applyCalendarChange(event, before, false)) { refresh(); return; }
        LocalReminder.rebuildAsync(this);
        if (!Event.NONE.equals(event.repeatRule)) {
            prefs.edit().remove(expiredPromptKey(event.id)).apply();
            syncOneToSystem(event, false);
            refresh();
            Toast.makeText(this, completed ? "本次已完成" : "已恢复未完成", Toast.LENGTH_SHORT).show();
            return;
        }
        if (completed && CalendarSyncPolicy.sends(SystemCalendarSync.mode(this))) {
            long oldSystemId = event.systemEventId;
            event.systemEventId = -1;
            store.setSystemEventId(event.id, -1);
            new Thread(() -> SystemCalendarSync.delete(getApplicationContext(), oldSystemId), "删除已完成待办提醒").start();
        } else {
            // 恢复未完成后允许它在将来再次过期并重新询问。
            prefs.edit().remove(expiredPromptKey(event.id)).apply();
            syncOneToSystem(event, false);
        }
        refresh();
        Event savedEvent = event;
        if (completed && overdueBeforeCompletion) list.post(() -> promptDeleteExpiredCompleted(savedEvent));
    }

    /** 在待办页寻找一条已完成且已经过期、尚未询问过的事项。 */
    private void promptNextExpiredCompletedTodo() {
        if (!todosOnly || section != Section.AGENDA) return;
        for (Event event : store.all()) {
            if (event.supportsCompletion() && event.completed && event.nextDateTime(LocalDate.now()).isBefore(LocalDateTime.now())
                    && !prefs.getBoolean(expiredPromptKey(event.id), false)) {
                promptDeleteExpiredCompleted(event); return;
            }
        }
    }

    /** 询问是否删除一条已经办结并过期的待办；保留后不在每次刷新时重复打扰。 */
    private void promptDeleteExpiredCompleted(Event event) {
        if (event == null || event.id <= 0) return;
        prefs.edit().putBoolean(expiredPromptKey(event.id), true).apply();
        new AlertDialog.Builder(this).setTitle("已办结待办已经过期")
                .setMessage("“" + event.title + "”已办结且超过设定时间，是否从茶茶日历中删除？")
                .setNegativeButton("保留", (dialog, which) -> promptNextExpiredCompletedTodo())
                .setPositiveButton("删除", (dialog, which) -> {
                    store.delete(event.id); prefs.edit().remove(expiredPromptKey(event.id)).apply(); LocalReminder.rebuildAsync(this); refresh();
                    list.post(this::promptNextExpiredCompletedTodo);
                }).show();
    }

    /** 生成一条事项的过期询问记录键。 */
    private String expiredPromptKey(long eventId) { return "expired_todo_prompt_" + eventId; }

    /** 显示年份和月份双滚轮，确认后让年历和月历一起跳转。 */
    private void showYearMonthPicker() {
        // 当前年月来自正在浏览的年视图或月视图。
        YearMonth current = section == Section.YEAR ? YearMonth.of(yearCalendar.getYear(), calendar.getMonth().getMonthValue()) : calendar.getMonth();
        // 两个数字滚轮横向并排，左边选年份，右边选月份。
        LinearLayout wheels = new LinearLayout(this); wheels.setGravity(Gravity.CENTER); wheels.setPadding(dp(20), dp(8), dp(20), 0);
        NumberPicker year = new NumberPicker(this); year.setMinValue(1900); year.setMaxValue(2200); year.setValue(current.getYear()); year.setWrapSelectorWheel(false);
        NumberPicker month = new NumberPicker(this); month.setMinValue(1); month.setMaxValue(12); month.setValue(current.getMonthValue()); month.setWrapSelectorWheel(true);
        String[] months = new String[12]; for (int i=0;i<12;i++) months[i]=(i+1)+"月"; month.setDisplayedValues(months);
        wheels.addView(year, new LinearLayout.LayoutParams(0, dp(190), 1)); wheels.addView(month, new LinearLayout.LayoutParams(0, dp(190), 1));
        new AlertDialog.Builder(this).setTitle("跳转到年月").setView(wheels).setNegativeButton("取消", null).setPositiveButton("跳转", (d,w) -> {
            YearMonth target = YearMonth.of(year.getValue(), month.getValue()); yearCalendar.setYear(target.getYear()); calendar.setMonth(target); todosOnly=false; switchSection(Section.MONTH); updateTabStyles(); updateTitle();
        }).show();
    }

    /** 仅在首次安装且数据库为空时写入三条示例事项，帮助用户理解功能。 */
    private void seedSamplesIfEmpty() {
        if (!store.all().isEmpty() || prefs.getBoolean("seeded", false)) return;
        LocalDate now = LocalDate.now();
        store.save(new Event(0, "相识纪念日", now.plusDays(38), "纪念日", -1, Event.YEARLY, null, false, -1, false, 0, 0, false));
        store.save(new Event(0, "家人生日", now.plusDays(69), "生日", -1, Event.YEARLY, null, false, -1, false, 0, 0, false));
        store.save(new Event(0, "车辆年检", now.plusDays(96), "待办", 15, Event.NONE, LocalTime.of(9, 0), false, -1, false, 0, 0, false));
        prefs.edit().putBoolean("seeded", true).apply();
    }

    /**
     * 从小组件进入后，在日程列表中寻找对应数据库编号，平滑移动到该行并闪烁两次。
     * 闪烁结束后打开同一条事项的只读详情；事项已被删除时安全结束，不显示错误页面。
     */
    private void revealWidgetEvent(long eventId) {
        if (pendingWidgetEventId != eventId) return;
        int position = -1;
        Event target = null;
        for (int index = 0; index < adapter.getCount(); index++) {
            Event candidate = adapter.getItem(index);
            if (candidate != null && candidate.id == eventId) { position = index; target = candidate; break; }
        }
        if (position < 0 || target == null) {
            // 事项可能已被删除；清除等待状态，避免影响下一次小组件点击。
            if (pendingWidgetEventId == eventId) pendingWidgetEventId = -1;
            return;
        }
        final int targetPosition = position;
        final Event targetEvent = target;
        list.smoothScrollToPositionFromTop(targetPosition, dp(8), 350);
        list.postDelayed(() -> flashEventRow(targetPosition, targetEvent), 420);
    }

    /** 让已定位的列表行产生两次明暗变化，然后展示其详情。 */
    private void flashEventRow(int position, Event event) {
        if (pendingWidgetEventId != event.id) return;
        int childIndex = position - list.getFirstVisiblePosition();
        View row = childIndex >= 0 && childIndex < list.getChildCount() ? list.getChildAt(childIndex) : null;
        if (row == null) {
            // 极端情况下目标行尚未完成布局，直接展示正确事项并结束定位状态。
            if (pendingWidgetEventId == event.id) pendingWidgetEventId = -1;
            showEventDetails(event);
            return;
        }
        LinearLayout rowLayout = (LinearLayout) row;
        // 在白色与应用蓝色之间往返两次；蓝色阶段把文字变白，形成明显的近似反色效果。
        ValueAnimator flash = ValueAnimator.ofArgb(Color.WHITE, accent, Color.WHITE, accent, Color.WHITE);
        eventFlashAnimator = flash;
        flash.setDuration(1100);
        flash.addUpdateListener(animation -> {
            // ListView 会复用离屏行；编号变化说明该视图已显示其他事项，必须立即停止。
            if (!(rowLayout.getTag() instanceof Long) || (Long) rowLayout.getTag() != event.id) {
                animation.cancel(); return;
            }
            int color = (int) animation.getAnimatedValue();
            if (row.getBackground() instanceof GradientDrawable) ((GradientDrawable) row.getBackground()).setColor(color);
            boolean bluePhase = Color.red(color) < 180;
            // 名称、日期、规则现为三个独立文字控件，定位闪烁时必须一起着色。
            LinearLayout information = (LinearLayout) rowLayout.getChildAt(1);
            for (int i = 0; i < information.getChildCount(); i++) {
                ((TextView) information.getChildAt(i)).setTextColor(bluePhase ? Color.WHITE : Color.rgb(25,28,35));
            }
            ((TextView) rowLayout.getChildAt(2)).setTextColor(bluePhase ? Color.WHITE : accent);
        });
        flash.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (eventFlashAnimator == animation) eventFlashAnimator = null;
                adapter.notifyDataSetChanged();
                if (pendingWidgetEventId == event.id) {
                    pendingWidgetEventId = -1;
                    showEventDetails(event);
                }
            }
        });
        flash.start();
    }

    /** 显示事项的只读信息；只有点击“编辑”后才进入原有编辑表单。 */
    private void showEventDetails(Event event) {
        if (event == null) return;
        if (detailsDialog != null && detailsDialog.isShowing()) {
            if (detailsEventId == event.id) return;
            detailsDialog.dismiss();
        }
        LocalDate today = LocalDate.now();
        LocalDate next = event.nextDate(today);
        long days = event.daysUntil(today);
        String countdown = event.isOverdue() ? "已过期" : days == 0 ? "今天" : days > 0 ? days + "天后" : "已过" + (-days) + "天";
        StringBuilder details = new StringBuilder()
                .append("类型：").append(event.type)
                .append("\n日期类型：").append(event.lunarBased ? "农历" : "公历")
                .append("\n设定日期：").append(event.displayDate(event.date));
        if (event.lunarBased) details.append("（公历").append(formatDate(event.date)).append("）");
        if (!event.timeLabel().isEmpty()) details.append("\n时间：").append(event.timeLabel());
        details.append("\n重复：").append(event.repeatLabel())
                .append("\n显示规则：").append(event.visibilityLabel())
                .append("\n下次发生：").append(event.displayDate(next)).append(" · ").append(countdown);
        if (Event.YEARLY.equals(event.repeatRule) || "纪念日".equals(event.type) || "生日".equals(event.type)) {
            int anniversaries = event.date.isAfter(today) ? 0 : Math.max(0, Period.between(event.date, today).getYears());
            details.append("\n周年提醒：已满").append(anniversaries).append("周年");
        }
        if (event.supportsCompletion()) details.append("\n状态：").append(event.isCompletedOn(LocalDate.now()) ? "已办结" : event.isOverdue() ? "未办结 · 已过期" : "未办结");
        if (event.plannedStart != null && event.plannedEnd != null) {
            details.append("\n计划区间：").append(formatDateTime(event.plannedStart)).append(" 至 ").append(formatDateTime(event.plannedEnd));
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(event.title).setMessage(details.toString())
                .setNegativeButton("关闭", null)
                .setPositiveButton("编辑", (ignored, which) -> showEventDialog(event)).create();
        detailsDialog = dialog;
        detailsEventId = event.id;
        dialog.setOnDismissListener(ignored -> {
            if (detailsDialog == dialog) { detailsDialog = null; detailsEventId = -1; }
            showPendingUpdateIfPossible();
        });
        dialog.show();
    }

    /**
     * 打开新增或编辑事项对话框。
     * 参数为空表示新增；不为空时把原事项内容填入表单，并在保存时更新同一主键。
     */
    private void showEventDialog(Event original) {
        // 使用单元素数组保存可变日期，便于日期选择回调更新它。
        // 从月历进入新增时默认使用上方选中的日期；编辑时仍使用事项原日期，之后都可手动调整。
        LocalDate defaultDate = section == Section.MONTH && calendar != null ? calendar.getSelectedDate() : LocalDate.now().plusDays(1);
        LocalDate[] chosen = { original == null ? defaultDate : original.date };
        // 农历字段与对应的公历落点同时保存，切换日期制时不会丢失同一天的换算结果。
        LunarDateUtils.LunarDate initialLunar = original != null && original.lunarBased
                ? new LunarDateUtils.LunarDate(LunarDateUtils.fromSolar(original.date).year, original.lunarMonth, original.lunarDay, original.lunarLeapMonth)
                : LunarDateUtils.fromSolar(chosen[0]);
        LunarDateUtils.LunarDate[] chosenLunar = {initialLunar};
        // 待办和普通日程默认使用上午九点，并保存分钟精度时间。
        LocalTime[] chosenTime = { original != null && original.time != null ? original.time : LocalTime.of(9, 0) };
        // 甘特计划默认从事项日期和时间开始，结束时间默认晚一小时。
        LocalDateTime[] plannedStart = { original != null && original.plannedStart != null ? original.plannedStart : LocalDateTime.of(chosen[0], chosenTime[0]) };
        LocalDateTime[] plannedEnd = { original != null && original.plannedEnd != null ? original.plannedEnd : plannedStart[0].plusHours(1) };
        // 表单纵向排列，各行统一使用“左标签、右控件”结构。
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(22), dp(8), dp(22), 0);
        // 名称是唯一必填的自由文本字段。
        EditText title = new EditText(this); title.setHint("名称，例如：结婚纪念日"); if (original != null) title.setText(original.title); box.addView(title, new LinearLayout.LayoutParams(-1, dp(56)));
        // 类型决定新事项的默认重复规则，但用户之后仍可手动修改。
        // 待办使用最频繁且功能最多，放在首项并成为新建事项的默认类型。
        String[] typeNames = {"待办", "普通日程", "纪念日", "生日", "倒数日"};
        Spinner type = spinner(typeNames);
        if (original != null) for (int index = 0; index < typeNames.length; index++) if (typeNames[index].equals(original.type)) type.setSelection(index);
        box.addView(labeled("类型", type));
        // 甘特开关默认关闭；编辑已有甘特事项时恢复原有开启状态。
        Switch ganttEnabled = new Switch(this);
        ganttEnabled.setChecked(original != null && original.plannedStart != null && original.plannedEnd != null);
        LinearLayout ganttSwitchRow = labeled("是否甘特", ganttEnabled);
        box.addView(ganttSwitchRow);
        // 日期制逐条保存。公历与农历是平行设定，不受月历全局显示开关影响。
        Spinner dateSystem = spinner(new String[]{"公历", "农历"});
        dateSystem.setSelection(original != null && original.lunarBased ? 1 : 0);
        box.addView(labeled("日期类型", dateSystem));
        // 同一个日期按钮会根据日期制打开系统公历选择器或应用内农历滚轮。
        Button date = new Button(this); date.setAllCaps(false);
        date.setText(dateSystem.getSelectedItemPosition() == 1 ? formatLunarChoice(chosenLunar[0], chosen[0]) : formatDate(chosen[0]));
        date.setOnClickListener(v -> {
            if (dateSystem.getSelectedItemPosition() == 0) {
                new DatePickerDialog(this, (picker,y,m,d) -> {
                    chosen[0] = LocalDate.of(y,m+1,d); chosenLunar[0] = LunarDateUtils.fromSolar(chosen[0]); date.setText(formatDate(chosen[0]));
                }, chosen[0].getYear(), chosen[0].getMonthValue()-1, chosen[0].getDayOfMonth()).show();
            } else showLunarDatePicker(date, chosen, chosenLunar);
        });
        LinearLayout dateRow = labeled("日期", date);
        box.addView(dateRow);
        // 时间行服务于待办和普通日程。纪念日、生日和倒数日保持全天事项。
        Button time = new Button(this); time.setAllCaps(false); time.setText(formatTime(chosenTime[0]));
        time.setOnClickListener(v -> new TimePickerDialog(this, (picker, hour, minute) -> {
            chosenTime[0] = LocalTime.of(hour, minute); time.setText(formatTime(chosenTime[0]));
        }, chosenTime[0].getHour(), chosenTime[0].getMinute(), true).show());
        LinearLayout timeRow = labeled("时间", time);
        box.addView(timeRow);
        Button planStart = new Button(this); planStart.setAllCaps(false); planStart.setText(formatDateTime(plannedStart[0]));
        LinearLayout planStartRow = labeled("甘特开始", planStart);
        Button planEnd = new Button(this); planEnd.setAllCaps(false); planEnd.setText(formatDateTime(plannedEnd[0]));
        LinearLayout planEndRow = labeled("甘特结束", planEnd);
        box.addView(planStartRow); box.addView(planEndRow);
        // 显示名称供用户选择，整数数组是数据库真正保存的提前天数。
        String[] visibilityNames = {"一直显示（默认）", "15天前显示", "7天前显示", "5天前显示", "3天前显示"};
        int[] visibilityValues = {-1, 15, 7, 5, 3};
        Spinner visibility = spinner(visibilityNames);
        if (original != null) for (int i=0;i<visibilityValues.length;i++) if (visibilityValues[i] == original.visibilityDays) visibility.setSelection(i);
        box.addView(labeled("下半区显示规则", visibility));
        // 中文重复名称与内部固定值按相同下标一一对应。
        String[] repeatNames = {"每年", "每半年", "每季", "每月", "每周", "每日", "不重复"};
        String[] repeatValues = {Event.YEARLY, Event.HALF_YEARLY, Event.QUARTERLY, Event.MONTHLY, Event.WEEKLY, Event.DAILY, Event.NONE};
        Spinner repeat = spinner(repeatNames);
        if (original != null) for (int i=0;i<repeatValues.length;i++) if (repeatValues[i].equals(original.repeatRule)) repeat.setSelection(i);
        box.addView(labeled("重复", repeat));
        // 统一控制普通日期和甘特区间的显示，避免两个日期入口同时出现。
        Runnable updateGanttFields = () -> {
            boolean planningType = type.getSelectedItemPosition() <= 1;
            boolean gantt = planningType && ganttEnabled.isChecked();
            ganttSwitchRow.setVisibility(planningType ? View.VISIBLE : View.GONE);
            timeRow.setVisibility(planningType ? View.VISIBLE : View.GONE);
            dateRow.setVisibility(gantt ? View.GONE : View.VISIBLE);
            planStartRow.setVisibility(gantt ? View.VISIBLE : View.GONE);
            planEndRow.setVisibility(gantt ? View.VISIBLE : View.GONE);
        };
        // 开启甘特时以当前日期为甘特开始日期，并保留原计划时长。
        ganttEnabled.setOnCheckedChangeListener((button, checked) -> {
            if (checked && type.getSelectedItemPosition() <= 1) {
                Duration duration = Duration.between(plannedStart[0], plannedEnd[0]);
                if (duration.isZero() || duration.isNegative()) duration = Duration.ofHours(1);
                plannedStart[0] = LocalDateTime.of(chosen[0], chosenTime[0]);
                plannedEnd[0] = plannedStart[0].plus(duration);
                planStart.setText(formatDateTime(plannedStart[0]));
                planEnd.setText(formatDateTime(plannedEnd[0]));
            }
            updateGanttFields.run();
        });
        // 修改甘特开始后，同步隐藏的“日期”和时间，使两种录入方式表示同一事项起点。
        planStart.setOnClickListener(v -> showDateTimePicker(planStart, plannedStart, () -> {
            chosen[0] = plannedStart[0].toLocalDate();
            chosenTime[0] = plannedStart[0].toLocalTime();
            chosenLunar[0] = LunarDateUtils.fromSolar(chosen[0]);
            date.setText(dateSystem.getSelectedItemPosition() == 1 ? formatLunarChoice(chosenLunar[0], chosen[0]) : formatDate(chosen[0]));
            time.setText(formatTime(chosenTime[0]));
        }));
        planEnd.setOnClickListener(v -> showDateTimePicker(planEnd, plannedEnd, null));
        // 类型变化时即时控制时间和甘特行；新建事项还会按类型给出合理的默认重复规则。
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateGanttFields.run();
                if (original == null) repeat.setSelection(position == 2 || position == 3 ? 0 : repeatValues.length - 1);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        updateGanttFields.run();
        dateSystem.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == 1) {
                    chosenLunar[0] = LunarDateUtils.fromSolar(chosen[0]);
                    date.setText(formatLunarChoice(chosenLunar[0], chosen[0]));
                } else date.setText(formatDate(chosen[0]));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });

        // 先创建对话框，再在显示后接管保存按钮，以便校验失败时保持窗口不关闭。
        ScrollView formScroll = new ScrollView(this); formScroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(original == null ? "新建日程" : "编辑日程").setView(formScroll)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        eventFormDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (eventFormDialog == dialog) eventFormDialog = null;
            showPendingUpdateIfPossible();
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) { title.setError("请输入名称"); return; }
            long id = original == null ? 0 : original.id;
            String selectedType = type.getSelectedItem().toString();
            boolean planningType = "普通日程".equals(selectedType) || "待办".equals(selectedType);
            boolean gantt = planningType && ganttEnabled.isChecked();
            if (gantt && !plannedEnd[0].isAfter(plannedStart[0])) {
                Toast.makeText(this, "甘特结束时间必须晚于开始时间", Toast.LENGTH_LONG).show(); return;
            }
            if (gantt) {
                chosen[0] = plannedStart[0].toLocalDate();
                chosenTime[0] = plannedStart[0].toLocalTime();
                chosenLunar[0] = LunarDateUtils.fromSolar(chosen[0]);
            }
            Event saved = new Event(id, name, chosen[0], selectedType,
                    visibilityValues[visibility.getSelectedItemPosition()], repeatValues[repeat.getSelectedItemPosition()],
                    planningType ? chosenTime[0] : null,
                    original != null && original.completed && planningType,
                    original == null ? -1 : original.systemEventId,
                    dateSystem.getSelectedItemPosition() == 1,
                    chosenLunar[0].month, chosenLunar[0].day, chosenLunar[0].leapMonth,
                    gantt ? plannedStart[0] : null, gantt ? plannedEnd[0] : null);
            // 只在重复锚点和规则未改变时保留已完成周期，修改计划本身则从新计划重新开始。
            if (original != null && planningType && !Event.NONE.equals(saved.repeatRule)
                    && original.supportsCompletion() && original.repeatRule.equals(saved.repeatRule) && original.date.equals(saved.date)) {
                saved.completedThrough = original.completedThrough;
            }
            store.save(saved);
            LocalReminder.rebuildAsync(this);
            prefs.edit().remove(expiredPromptKey(saved.id)).apply();
            syncOneToSystem(saved, true);
            dialog.dismiss(); refresh();
        }));
        dialog.show();
    }

    /** 长按事项后显示删除确认，避免误触造成数据丢失。 */
    private void confirmDelete(Event event) {
        new AlertDialog.Builder(this).setTitle("删除“" + event.title + "”？").setMessage("删除后可在回收站内恢复。")
                .setNegativeButton("取消", null).setPositiveButton("删除", (d,w) -> {
                    long systemEventId;
                    synchronized (SystemCalendarSync.class) {
                        Event latest = store.all().stream().filter(item -> item.id == event.id).findFirst().orElse(null);
                        systemEventId = latest == null ? -1 : latest.systemEventId;
                        store.delete(event.id);
                    }
                    LocalReminder.rebuildAsync(this);
                    prefs.edit().remove(expiredPromptKey(event.id)).apply();
                    new Thread(() -> SystemCalendarSync.delete(getApplicationContext(), systemEventId), "删除系统日历事项").start();
                    refresh();
                }).show();
    }

    /** 在三点按钮旁显示翻页、设置、同步、天气来源和关于菜单。 */
    private void showMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        if (section == Section.YEAR) {
            popup.getMenu().add("上一年");
            popup.getMenu().add("下一年");
        }
        popup.getMenu().add("设置"); popup.getMenu().add("数据导出与导入"); popup.getMenu().add("系统日历同步"); popup.getMenu().add("提醒方式");
        popup.getMenu().add("搜索与筛选");
        popup.getMenu().add("回收站");
        popup.getMenu().add("关于天气来源"); popup.getMenu().add("关于");
        popup.setOnMenuItemClickListener(item -> {
            String s = item.getTitle().toString();
            if (s.equals("上一月")) calendar.previousMonth();
            else if (s.equals("下一月")) calendar.nextMonth();
            else if (s.equals("上一年")) yearCalendar.setYear(yearCalendar.getYear()-1);
            else if (s.equals("下一年")) yearCalendar.setYear(yearCalendar.getYear()+1);
            else if (s.equals("设置")) showSettings();
            else if (s.equals("数据导出与导入")) showBackupSettings();
            else if (s.equals("系统日历同步")) showCalendarSyncInfo();
            else if (s.equals("提醒方式")) showReminderSettings();
            else if (s.equals("搜索与筛选")) showSearch();
            else if (s.equals("回收站")) showTrash();
            else if (s.equals("关于天气来源")) showWeatherInfo();
            else if (s.equals("关于")) showAbout();
            updateTitle(); return true;
        }); popup.show();
    }

    private void showSearch() {
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(18), dp(8), dp(18), dp(8));
        EditText name = new EditText(this); name.setHint("事项名称"); name.setText(searchName); form.addView(name);
        Spinner type = spinner(EventSearch.TYPES), completed = spinner(new String[]{"全部完成状态", "未完成", "已完成"}), lunar = spinner(new String[]{"全部历法", "公历事项", "农历事项"});
        type.setSelection(searchType); completed.setSelection(searchCompleted); lunar.setSelection(searchLunar);
        form.addView(type); form.addView(completed); form.addView(lunar);
        EditText from = searchDate("开始日期（可空，长按选择）", searchFrom), until = searchDate("结束日期（可空，长按选择）", searchUntil);
        form.addView(from); form.addView(until);
        form.addView(text("按已保存系列搜索，每项最多显示一次；日期区间检查该区间是否发生。", 13, Color.DKGRAY, false));
        ScrollView scroll = new ScrollView(this); scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("搜索与筛选").setView(scroll).setNegativeButton("取消", null)
                .setNeutralButton("清除筛选", (d,w) -> { searchName = searchFrom = searchUntil = ""; searchType = searchCompleted = searchLunar = 0; refresh(); })
                .setPositiveButton("搜索", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = from.getText().toString().trim(), b = until.getText().toString().trim();
            try { LocalDate start = a.isEmpty() ? null : LocalDate.parse(a), end = b.isEmpty() ? null : LocalDate.parse(b);
                if (start != null && end != null && end.isBefore(start)) throw new IllegalArgumentException();
            } catch (Exception invalid) { new AlertDialog.Builder(this).setTitle("日期不正确").setMessage("请输入 YYYY-MM-DD，结束日期不能早于开始日期。").setPositiveButton("确定", null).show(); return; }
            searchName = name.getText().toString().trim(); searchFrom = a; searchUntil = b; searchType = type.getSelectedItemPosition();
            searchCompleted = completed.getSelectedItemPosition(); searchLunar = lunar.getSelectedItemPosition();
            ganttMode = false; todosOnly = false; switchSection(Section.AGENDA); replaceForAgenda(); updateTabStyles(); dialog.dismiss();
        })); dialog.show();
    }

    private EditText searchDate(String hint, String value) {
        EditText date = new EditText(this); date.setSingleLine(true); date.setHint(hint); date.setText(value);
        date.setOnLongClickListener(v -> {
            LocalDate initial; try { initial = LocalDate.parse(date.getText().toString()); } catch (Exception ignored) { initial = LocalDate.now(); }
            new DatePickerDialog(this, (d,y,m,day) -> date.setText(LocalDate.of(y,m+1,day).toString()), initial.getYear(), initial.getMonthValue()-1, initial.getDayOfMonth()).show(); return true;
        }); return date;
    }

    private void showTrash() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(8), dp(18), dp(8));
        Spinner days = spinner(new String[]{"保留 7 天", "保留 30 天"}); days.setSelection(prefs.getInt("trash_days", 30) == 7 ? 0 : 1); box.addView(days);
        box.addView(text("过期事项不再提供恢复。永久删除或清空将清除事项内容，无法恢复。", 13, Color.DKGRAY, false));
        LinearLayout rows = new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL); box.addView(rows);
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("回收站").setView(scroll)
                .setNeutralButton("清空回收站", null).setNegativeButton("关闭", null)
                .setPositiveButton("保存保留期", (d,w) -> prefs.edit().putInt("trash_days", days.getSelectedItemPosition() == 0 ? 7 : 30).apply()).create();
        dialog.setOnShowListener(d -> populateTrash(rows, dialog));
        dialog.show();
    }

    private void populateTrash(LinearLayout rows, AlertDialog dialog) {
        List<Event> events = store.trash(prefs.getInt("trash_days", 30));
        int count = store.trashCount(); rows.removeAllViews();
        rows.addView(text(events.isEmpty() ? "回收站暂无可恢复事项" : "共 " + events.size() + " 条可恢复事项", 14, Color.DKGRAY, false));
        Button clear = dialog.getButton(DialogInterface.BUTTON_NEUTRAL); clear.setEnabled(count > 0);
        clear.setOnClickListener(v -> confirmDiscardTrash(rows, dialog, null, "回收站中的全部 " + count + " 条事项"));
        for (Event event : events) {
            LinearLayout entry = new LinearLayout(this); entry.setOrientation(LinearLayout.VERTICAL); entry.setPadding(0, dp(12), 0, dp(8));
            entry.addView(text(event.title, 16, Color.rgb(32,39,55), true));
            entry.addView(text(event.type + " · " + event.date, 13, Color.DKGRAY, false));
            LinearLayout actions = new LinearLayout(this); actions.setGravity(Gravity.END);
            Button restore = backupButton("恢复", () -> new AlertDialog.Builder(this).setTitle("恢复此事项？")
                    .setMessage("日期、重复及完成进度一并恢复。").setNegativeButton("取消", null).setPositiveButton("恢复", (d,w) -> {
                        if (store.restore(event.id, prefs.getInt("trash_days", 30))) {
                            for (Event restored : store.all()) if (restored.id == event.id) { syncOneToSystem(restored, false); break; }
                            LocalReminder.rebuildAsync(this); refresh();
                        }
                        populateTrash(rows, dialog);
                    }).show());
            Button remove = backupButton("永久删除", () -> confirmDiscardTrash(rows, dialog, event.id, "“" + event.title + "”"));
            restore.setContentDescription("恢复：" + event.title); remove.setContentDescription("永久删除：" + event.title);
            actions.addView(restore, new LinearLayout.LayoutParams(-2, dp(48))); actions.addView(remove, new LinearLayout.LayoutParams(-2, dp(48)));
            entry.addView(actions); rows.addView(entry);
        }
    }

    private void confirmDiscardTrash(LinearLayout rows, AlertDialog dialog, Long id, String description) {
        new AlertDialog.Builder(this).setTitle(id == null ? "清空回收站？" : "永久删除此事项？")
                .setMessage("将永久删除" + description + "，无法恢复。")
                .setNegativeButton("取消", null).setPositiveButton("永久删除", (d,w) -> {
                    int removed = store.discardTrash(id); populateTrash(rows, dialog);
                    Toast.makeText(this, "已永久删除 " + removed + " 条事项", Toast.LENGTH_SHORT).show();
                }).show();
    }

    /** 显示已安装版本、GitHub 项目地址和联网取得的最新正式版本。 */
    private void showAbout() {
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), 0);
        content.addView(text("茶茶日历", 21, Color.rgb(25,28,35), true), new LinearLayout.LayoutParams(-1, dp(42)));
        content.addView(text("已安装版本：" + installedVersion(), 15, Color.rgb(50,56,68), false), new LinearLayout.LayoutParams(-1, dp(36)));
        GitHubReleaseChecker.Release cached = GitHubReleaseChecker.cached(this);
        TextView latest = text("最新版本：" + (cached == null ? "正在检测…" : cached.version), 15, Color.rgb(50,56,68), false);
        content.addView(latest, new LinearLayout.LayoutParams(-1, dp(36)));
        TextView address = text(GitHubReleaseChecker.PROJECT_URL, 13, accent, false); address.setSingleLine(false);
        address.setOnClickListener(v -> openUrl(GitHubReleaseChecker.PROJECT_URL));
        content.addView(address, new LinearLayout.LayoutParams(-1, dp(58)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("关于").setView(content)
                .setNegativeButton("关闭", null).setNeutralButton("检查更新", null)
                .setPositiveButton("打开 GitHub", (ignored, which) -> openUrl(GitHubReleaseChecker.PROJECT_URL)).create();
        aboutDialog = dialog;
        dialog.setOnShowListener(ignored -> {
            updateAboutAction(cached);
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> checkForUpdates(true, latest));
        });
        dialog.setOnDismissListener(ignored -> {
            if (aboutDialog == dialog) aboutDialog = null;
            showPendingUpdateIfPossible();
        });
        dialog.show();
        checkForUpdates(false, latest);
    }

    private void updateAboutAction(GitHubReleaseChecker.Release release) {
        AlertDialog dialog = aboutDialog;
        if (dialog == null || !dialog.isShowing()) return;
        boolean newer = release != null && GitHubReleaseChecker.isNewer(release.version, installedVersion());
        Button button = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        button.setText(newer ? "下载更新" : "打开 GitHub");
        button.setOnClickListener(v -> {
            if (newer) pendingRelease = null;
            dialog.dismiss();
            openUrl(newer ? release.updateUrl() : GitHubReleaseChecker.PROJECT_URL);
        });
    }

    /** 请求最新版本；自动检查尊重“跳过此版本”，手动检查仍会报告该版本。 */
    private void checkForUpdates(boolean manual, TextView latestLabel) {
        if (latestLabel != null) waitingReleaseLabel = latestLabel;
        if (checkingRelease) return;
        checkingRelease = true;
        if (latestLabel != null) latestLabel.setText("最新版本：正在检测…");
        GitHubReleaseChecker.check(this, (release, error) -> {
            checkingRelease = false;
            TextView label = waitingReleaseLabel != null ? waitingReleaseLabel : latestLabel;
            waitingReleaseLabel = null;
            if (label != null) label.setText(release == null ? "最新版本：检测失败" :
                    "最新版本：" + release.version + (error == null ? "" : "（缓存）"));
            updateAboutAction(release);
            if (release == null) {
                if (manual) Toast.makeText(this, "暂时无法连接 GitHub，请稍后重试", Toast.LENGTH_LONG).show();
                return;
            }
            boolean newer = GitHubReleaseChecker.isNewer(release.version, installedVersion());
            String skipped = prefs.getString("skipped_release_tag", "");
            if (newer && (manual || !release.tag.equals(skipped))) {
                pendingRelease = release; showPendingUpdateIfPossible();
            } else if (manual) Toast.makeText(this, newer ? "此版本已被跳过，可在下一个版本发布时收到提示" : "当前已是最新版本", Toast.LENGTH_SHORT).show();
        });
    }

    /** 仅在其他业务窗口都关闭后显示更新提示，避免启动入口产生窗口叠加。 */
    private void showPendingUpdateIfPossible() {
        if (pendingRelease == null || isFinishing() || updateDialog != null && updateDialog.isShowing()
                || detailsDialog != null && detailsDialog.isShowing()
                || eventFormDialog != null && eventFormDialog.isShowing()
                || aboutDialog != null && aboutDialog.isShowing()) return;
        GitHubReleaseChecker.Release release = pendingRelease; pendingRelease = null;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("发现新版本 " + release.version)
                .setMessage("当前版本：" + installedVersion() + "\n最新版本：" + release.version)
                .setNegativeButton("取消", null)
                .setNeutralButton("跳过此版本", (ignored, which) -> prefs.edit().putString("skipped_release_tag", release.tag).apply())
                .setPositiveButton("更新", (ignored, which) -> openUrl(release.updateUrl())).create();
        updateDialog = dialog;
        dialog.setOnDismissListener(ignored -> { if (updateDialog == dialog) updateDialog = null; });
        dialog.show();
    }

    /** 交给手机浏览器打开项目页或安装包下载地址。 */
    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception error) { Toast.makeText(this, "没有找到可打开链接的应用", Toast.LENGTH_LONG).show(); }
    }

    /** 从系统实际安装包读取展示版本号；异常时返回未知，不显示内部版本号。 */
    private String installedVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException error) { return "未知"; }
    }

    /** 显示周数、农历、小组件背景和字号设置，并把结果持久化。 */
    private void showSettings() {
        LinearLayout settings = new LinearLayout(this); settings.setOrientation(LinearLayout.VERTICAL); settings.setPadding(dp(18), dp(8), dp(18), 0);
        Spinner nightMode = spinner(new String[]{"关闭", "开启", "定时"});
        nightMode.setSelection(Math.max(0, Math.min(2, prefs.getInt(NightMode.MODE, NightSchedule.OFF))));
        int[] nightTimes = {NightMode.start(prefs), NightMode.end(prefs)};
        Button nightStart = nightTimeButton(nightTimes, 0), nightEnd = nightTimeButton(nightTimes, 1);
        settings.addView(labeled("夜间模式", nightMode));
        settings.addView(labeled("开启时间", nightStart)); settings.addView(labeled("结束时间", nightEnd));
        nightMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                nightStart.setEnabled(position == NightSchedule.TIMED); nightEnd.setEnabled(position == NightSchedule.TIMED);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        Switch weeks = settingsSwitch("在最左侧显示这是今年第几周", prefs.getBoolean("week_numbers", true));
        settings.addView(weeks, new LinearLayout.LayoutParams(-1, dp(54)));
        Switch lunar = settingsSwitch("在月历日期格中显示农历", prefs.getBoolean("show_lunar_dates", true));
        settings.addView(lunar, new LinearLayout.LayoutParams(-1, dp(54)));
        Switch festivals = settingsSwitch("显示传统节日和常用节日", prefs.getBoolean("show_festivals", true));
        Switch holidays = settingsSwitch("显示法定放假与补班（联网更新）", prefs.getBoolean("show_public_holidays", true));
        Switch terms = settingsSwitch("显示二十四节气", prefs.getBoolean("show_solar_terms", true));
        settings.addView(festivals, new LinearLayout.LayoutParams(-1, dp(50)));
        settings.addView(holidays, new LinearLayout.LayoutParams(-1, dp(50)));
        settings.addView(terms, new LinearLayout.LayoutParams(-1, dp(50)));
        Switch widgetRefresh = settingsSwitch("显示小组件刷新按钮", prefs.getBoolean("show_widget_refresh", false));
        settings.addView(widgetRefresh, new LinearLayout.LayoutParams(-1, dp(50)));
        Button updateHolidays = new Button(this); updateHolidays.setAllCaps(false); updateHolidays.setText("立即更新今年法定节假日");
        updateHolidays.setOnClickListener(v -> requestHolidayUpdate(LocalDate.now().getYear(), true, true));
        settings.addView(updateHolidays, new LinearLayout.LayoutParams(-1, dp(48)));
        Button backup = backupButton("数据导出与导入", this::showBackupSettings);
        settings.addView(backup, new LinearLayout.LayoutParams(-1, dp(48)));
        settings.addView(backupButton("系统日历同步", this::showCalendarSyncInfo), new LinearLayout.LayoutParams(-1, dp(48)));
        settings.addView(backupButton("提醒方式、声音与震动", this::showReminderSettings), new LinearLayout.LayoutParams(-1, dp(48)));
        TextView holidayNote = text("联网更新只发送年份，不上传日程、待办或纪念日；失败时继续使用缓存和内置安排。", 12, Color.rgb(105,112,128), false);
        settings.addView(holidayNote, new LinearLayout.LayoutParams(-1, dp(48)));
        String[] transparencyNames = {"不透明", "透明 15%", "透明 30%", "透明 45%", "透明 60%"};
        int[] transparencyValues = {0, 15, 30, 45, 60};
        Spinner transparency = spinner(transparencyNames);
        int currentTransparency = prefs.getInt("widget_transparency", 15);
        for (int i = 0; i < transparencyValues.length; i++) if (transparencyValues[i] == currentTransparency) transparency.setSelection(i);
        settings.addView(labeled("小组件背景", transparency));
        String[] fontLevels = {"1级（当前默认）", "2级", "3级", "4级", "5级（全屏组件）"};
        Spinner headerFont = spinner(fontLevels); headerFont.setSelection(Math.max(0, Math.min(4, prefs.getInt("widget_header_font_level", 1) - 1)));
        Spinner eventFont = spinner(fontLevels); eventFont.setSelection(Math.max(0, Math.min(4, prefs.getInt("widget_event_font_level", 1) - 1)));
        settings.addView(labeled("顶部时间日期", headerFont));
        settings.addView(labeled("下方事项文字", eventFont));
        TextView colorNote = text("整体配色（圆盘选色）", 14, Color.rgb(60,68,86), true);
        settings.addView(colorNote, new LinearLayout.LayoutParams(-1, dp(34)));
        ColorWheelView wheel = new ColorWheelView(this); wheel.setColor(accent);
        TextView colorPreview = text("当前配色", 13, Color.WHITE, true); colorPreview.setGravity(Gravity.CENTER);
        GradientDrawable previewBackground = new GradientDrawable(); previewBackground.setCornerRadius(dp(14)); previewBackground.setColor(accent); colorPreview.setBackground(previewBackground);
        wheel.setListener(color -> previewBackground.setColor(color));
        settings.addView(wheel, new LinearLayout.LayoutParams(-1, dp(180)));
        SeekBar brightness = new SeekBar(this); brightness.setMax(85); brightness.setProgress(Math.round((wheel.getValue() - .15f) * 100));
        brightness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) { wheel.setValue(.15f + progress / 100f); }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        settings.addView(brightness, new LinearLayout.LayoutParams(-1, dp(38)));
        settings.addView(colorPreview, new LinearLayout.LayoutParams(-1, dp(42)));
        TextView powerNote = text("透明度仅在组件刷新时选择背景资源，不增加后台刷新频率。", 12, Color.rgb(105,112,128), false);
        settings.addView(powerNote, new LinearLayout.LayoutParams(-1, dp(42)));
        // 设置项较多时放进滚动容器，避免小屏手机底部选项和确认按钮被截断。
        ScrollView settingsScroll = new ScrollView(this); settingsScroll.addView(settings);
        AlertDialog settingsDialog = new AlertDialog.Builder(this).setTitle("设置").setView(settingsScroll).setNegativeButton("取消", null).setPositiveButton("完成", null).create();
        settingsDialog.show();
        settingsDialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (nightMode.getSelectedItemPosition() == NightSchedule.TIMED && !NightSchedule.valid(nightTimes[0], nightTimes[1])) {
                new AlertDialog.Builder(this).setTitle("时间设置无效").setMessage("开启和结束时间不能相同。").setPositiveButton("确定", null).show(); return;
            }
            prefs.edit().putBoolean("week_numbers", weeks.isChecked()).putBoolean("show_lunar_dates", lunar.isChecked())
                    .putBoolean("show_festivals", festivals.isChecked()).putBoolean("show_public_holidays", holidays.isChecked())
                    .putBoolean("show_solar_terms", terms.isChecked())
                    .putInt("widget_transparency", transparencyValues[transparency.getSelectedItemPosition()])
                    .putInt("widget_header_font_level", headerFont.getSelectedItemPosition() + 1)
                    .putInt("widget_event_font_level", eventFont.getSelectedItemPosition() + 1)
                    .putBoolean("show_widget_refresh", widgetRefresh.isChecked())
                    .putInt("theme_accent", wheel.getColor()).putInt(NightMode.MODE, nightMode.getSelectedItemPosition())
                    .putInt(NightMode.START, nightTimes[0]).putInt(NightMode.END, nightTimes[1]).apply();
            calendar.setShowWeekNumbers(weeks.isChecked()); calendar.setShowLunarDates(lunar.isChecked());
            refreshCalendarCulture(); if (holidays.isChecked()) requestHolidayUpdate(calendar.getMonth().getYear(), false, false); updateWidgets(); NightMode.schedule(this); settingsDialog.dismiss(); recreate();
        });
    }
    private Button nightTimeButton(int[] times, int index) {
        Button button = new Button(this); button.setText(NightSchedule.format(times[index])); button.setAllCaps(false);
        button.setOnClickListener(v -> new TimePickerDialog(this, (picker, hour, minute) -> {
            times[index] = hour * 60 + minute; button.setText(NightSchedule.format(times[index]));
        }, times[index] / 60, times[index] % 60, true).show());
        return button;
    }

    /** 配置 WebDAV，并明确只提供用户触发的单次导出和导入。 */
    private void showBackupSettings() {
        WebDavCredentials saved = WebDavCredentials.load(this);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(6), dp(18), 0);
        EditText address = new EditText(this); address.setHint("http:// 或 https:// 地址（可带端口和文件夹路径）"); address.setText(saved.address); address.setSingleLine(true);
        EditText username = new EditText(this); username.setHint("用户名"); username.setText(saved.username); username.setSingleLine(true);
        EditText password = new EditText(this); password.setHint("密码"); password.setText(saved.password); password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(labeled("WebDAV 地址", address)); box.addView(labeled("用户名", username)); box.addView(labeled("密码", password));
        box.addView(backupButton("保存 WebDAV 配置", () -> {
            if (saveWebDav(address, username, password)) Toast.makeText(this, "WebDAV 配置已保存", Toast.LENGTH_SHORT).show();
        }));
        TextView note = text("备份位置：/ChaChaCalendar/" + BackupCodec.FILE_NAME + "。\n导入会在确认后替换本机全部事项。密码由 Android Keystore 加密保存。", 12, Color.rgb(105,112,128), false);
        box.addView(note, new LinearLayout.LayoutParams(-1, -2));
        Button localExport = backupButton("导出到本地文件", () -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, BackupCodec.FILE_NAME), REQUEST_EXPORT_BACKUP));
        Button localImport = backupButton("从本地文件导入", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_IMPORT_BACKUP));
        Button remoteExport = backupButton("导出到 WebDAV", () -> runWebDav(true, address, username, password));
        Button remoteImport = backupButton("从 WebDAV 导入", () -> runWebDav(false, address, username, password));
        box.addView(localExport); box.addView(localImport); box.addView(remoteExport); box.addView(remoteImport);
        ScrollView scroll = new ScrollView(this); scroll.addView(box);
        new AlertDialog.Builder(this).setTitle("数据导出与导入").setView(scroll).setPositiveButton("关闭", null).show();
    }

    private Button backupButton(String label, Runnable action) {
        Button button = new Button(this); button.setAllCaps(false); button.setText(label); button.setOnClickListener(v -> action.run()); return button;
    }

    private boolean saveWebDav(EditText address, EditText username, EditText password) {
        try { WebDavCredentials.save(this, address.getText().toString(), username.getText().toString(), password.getText().toString()); return true; }
        catch (Exception error) { Toast.makeText(this, "WebDAV 配置保存失败：" + error.getMessage(), Toast.LENGTH_LONG).show(); return false; }
    }

    private void runWebDav(boolean export, EditText address, EditText username, EditText password) {
        if (!saveWebDav(address, username, password)) return;
        WebDavCredentials credentials = WebDavCredentials.load(this);
        if (credentials.address.isEmpty()) { Toast.makeText(this, "请先填写 http:// 或 https:// WebDAV 地址", Toast.LENGTH_LONG).show(); return; }
        new Thread(() -> {
            try {
                if (export) WebDavClient.put(credentials.address, credentials.username, credentials.password, createBackup());
                else handleDecodedBackup(BackupCodec.decode(new ByteArrayInputStream(WebDavClient.get(credentials.address, credentials.username, credentials.password))));
                if (export) runOnUiThread(() -> Toast.makeText(this, "已手动导出到 WebDAV", Toast.LENGTH_LONG).show());
            } catch (Exception error) { showBackupError(error); }
        }, export ? "WebDAV手动导出" : "WebDAV手动导入").start();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                if (requestCode == REQUEST_EXPORT_BACKUP) {
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                        if (out == null) throw new IOException("无法写入所选文件"); out.write(createBackup());
                    }
                    runOnUiThread(() -> Toast.makeText(this, "本地备份已导出", Toast.LENGTH_LONG).show());
                } else if (requestCode == REQUEST_IMPORT_BACKUP) {
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IOException("无法读取所选文件"); handleDecodedBackup(BackupCodec.decode(in));
                    }
                }
            } catch (Exception error) { showBackupError(error); }
        }, "本地备份文件").start();
    }

    private byte[] createBackup() throws IOException {
        HashMap<String, String> settings = new HashMap<>();
        String[] booleans = {"week_numbers", "show_lunar_dates", "show_festivals", "show_public_holidays", "show_solar_terms", "show_widget_refresh"};
        for (String key : booleans) settings.put(key, Boolean.toString(prefs.getBoolean(key, !"show_widget_refresh".equals(key))));
        String[] integers = {"widget_transparency", "widget_header_font_level", "widget_event_font_level", "theme_accent"};
        int[] defaults = {15, 1, 1, DEFAULT_ACCENT};
        for (int i = 0; i < integers.length; i++) settings.put(integers[i], Integer.toString(prefs.getInt(integers[i], defaults[i])));
        return BackupCodec.encode(store.all(), settings);
    }

    private void handleDecodedBackup(BackupCodec.Data backup) {
        runOnUiThread(() -> new AlertDialog.Builder(this).setTitle("确认导入备份")
                .setMessage("已验证备份完整性，共 " + backup.events.size() + " 条事项。继续将替换本机全部事项，此操作不可撤销。")
                .setNegativeButton("取消", null).setPositiveButton("替换并导入", (d, w) -> importBackup(backup)).show());
    }

    private void importBackup(BackupCodec.Data backup) {
        new Thread(() -> {
            try {
                List<Event> previous = store.all();
                store.replaceAll(backup.events); applyBackupSettings(backup.settings);
                LocalReminder.rebuildAsync(this);
                if (SystemCalendarSync.hasPermission(this)) {
                    for (Event event : previous) SystemCalendarSync.delete(getApplicationContext(), event.systemEventId);
                    for (Event event : backup.events) SystemCalendarSync.syncStored(getApplicationContext(), store, event.id);
                }
                runOnUiThread(() -> { updateWidgets(); Toast.makeText(this, "备份导入完成", Toast.LENGTH_LONG).show(); recreate(); });
            } catch (Exception error) { showBackupError(error); }
        }, "导入日历备份").start();
    }

    private void applyBackupSettings(Map<String, String> values) {
        SharedPreferences.Editor editor = prefs.edit();
        String[] booleans = {"week_numbers", "show_lunar_dates", "show_festivals", "show_public_holidays", "show_solar_terms", "show_widget_refresh"};
        for (String key : booleans) if (values.containsKey(key)) editor.putBoolean(key, Boolean.parseBoolean(values.get(key)));
        String[] integers = {"widget_transparency", "widget_header_font_level", "widget_event_font_level", "theme_accent"};
        for (String key : integers) if (values.containsKey(key)) try { editor.putInt(key, Integer.parseInt(values.get(key))); } catch (NumberFormatException ignored) { }
        editor.putBoolean("seeded", true).apply();
    }

    private void showBackupError(Exception error) {
        runOnUiThread(() -> Toast.makeText(this, "操作失败：" + (error.getMessage() == null ? "未知错误" : error.getMessage()), Toast.LENGTH_LONG).show());
    }

    /**
     * 按三个独立开关生成当前六周网格的文化日期标签。
     * 同一天有多项时优先显示法定放假/补班，其次节气，最后显示节日。
     */
    private void refreshCalendarCulture() {
        if (calendar == null) return;
        boolean showFestivals = prefs.getBoolean("show_festivals", true);
        boolean showHolidays = prefs.getBoolean("show_public_holidays", true);
        boolean showTerms = prefs.getBoolean("show_solar_terms", true);
        HashMap<LocalDate, String> labels = new HashMap<>();
        LocalDate first = calendar.getMonth().atDay(1);
        LocalDate start = first.minusDays(first.getDayOfWeek().getValue() - 1L);
        HashMap<Integer, Map<LocalDate, HolidayRepository.HolidayInfo>> holidayYears = new HashMap<>();
        for (int index = 0; index < 42; index++) {
            LocalDate date = start.plusDays(index); String label = null;
            if (showFestivals) {
                List<String> names = CalendarCultureUtils.festivalNames(date);
                if (!names.isEmpty()) label = names.get(0);
            }
            if (showTerms) {
                String term = CalendarCultureUtils.solarTerm(date); if (!term.isEmpty()) label = term;
            }
            if (showHolidays) {
                Map<LocalDate, HolidayRepository.HolidayInfo> yearData = holidayYears.computeIfAbsent(date.getYear(), year -> HolidayRepository.year(this, year));
                HolidayRepository.HolidayInfo holiday = yearData.get(date); if (holiday != null) label = holiday.label();
            }
            if (label != null) labels.put(date, label.length() > 6 ? label.substring(0, 6) : label);
        }
        calendar.setCulturalLabels(labels);
    }

    /** 在后台按年更新法定节假日，成功后重绘月历；自动更新失败时保持静默和旧缓存。 */
    private void requestHolidayUpdate(int year, boolean force, boolean showResult) {
        if (!prefs.getBoolean("show_public_holidays", true) && !force) return;
        synchronized (holidayYearsLoading) {
            if (holidayYearsLoading.contains(year) || (!force && !HolidayRepository.needsRefresh(this, year))) return;
            holidayYearsLoading.add(year);
        }
        new Thread(() -> {
            boolean success = HolidayRepository.updateYear(getApplicationContext(), year);
            synchronized (holidayYearsLoading) { holidayYearsLoading.remove(year); }
            runOnUiThread(() -> {
                refreshCalendarCulture(); updateWidgets();
                if (showResult) Toast.makeText(this, success ? year + "年法定节假日已更新" : "更新失败，继续使用本地缓存或内置安排", Toast.LENGTH_LONG).show();
            });
        }, "更新法定节假日").start();
    }

    /** 两种提醒来源互斥，避免系统日历和本机通知对同一事项双响。 */
    private void showReminderSettings() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        Spinner source = spinner(new String[]{"系统日历提醒", "茶茶直接提醒"});
        source.setSelection(LocalReminder.source(this));
        box.addView(labeled("提醒来源", source));
        TextView note = text("系统日历提醒依赖手机已安装的日历应用及其通知设置。茶茶直接提醒使用系统定时功能，无需常驻后台；全天事项上午 9 点提醒。声音、震动和横幅由系统通知设置决定。切换后会移除茶茶写入系统日历的重复提醒；从系统日历导入的原有提醒仍由原日历管理。", 13, Color.rgb(96,103,120), false);
        box.addView(note);
        box.addView(backupButton("设置茶茶提醒的声音、震动与通知", () -> {
            try { LocalReminder.openNotificationSettings(this); }
            catch (android.content.ActivityNotFoundException error) {
                Toast.makeText(this, "请到系统设置中打开茶茶日历的通知设置", Toast.LENGTH_LONG).show();
            }
        }));
        new AlertDialog.Builder(this).setTitle("提醒方式").setView(box).setNegativeButton("取消", null)
                .setPositiveButton("保存", (dialog, which) -> {
                    prefs.edit().putInt("reminder_source", source.getSelectedItemPosition()).apply();
                    LocalReminder.rebuildAsync(this);
                    if (SystemCalendarSync.hasPermission(this) && CalendarSyncPolicy.sends(SystemCalendarSync.mode(this))) syncAllToSystem();
                    if (source.getSelectedItemPosition() == LocalReminder.DIRECT && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, LocalReminder.NOTIFICATION_PERMISSION_REQUEST);
                }).show();
    }

    /** 展示系统日历同步状态，并允许用户重新授权或立即补同步。 */
    private void showCalendarSyncInfo() {
        boolean granted = SystemCalendarSync.hasPermission(this);
        if (!granted) {
            new AlertDialog.Builder(this).setTitle("系统日历同步").setMessage("授权后可选择同步方式。默认仅茶茶日历写入系统日历，不读取系统事项；拒绝不影响本地功能。")
                    .setNegativeButton("取消", null).setPositiveButton("去授权", (dialog, which) -> requestCalendarPermission()).show();
            return;
        }
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(8), dp(18), dp(8));
        Spinner direction = spinner(CalendarSyncPolicy.LABELS); direction.setSelection(SystemCalendarSync.mode(this));
        box.addView(labeled("同步方式", direction));
        List<SystemCalendarSync.CalendarChoice> choices = SystemCalendarSync.calendars(this);
        String[] labels = new String[choices.size() + 1]; labels[0] = "请选择（不自动接入）";
        int selected = 0;
        for (int i = 0; i < choices.size(); i++) {
            labels[i + 1] = choices.get(i).label;
            if (choices.get(i).id == SystemCalendarSync.selectedCalendar(this)) selected = i + 1;
        }
        Spinner source = spinner(labels); source.setSelection(selected); box.addView(labeled("接入系统日历", source));
        TextView note = text("反向、双向仅接入所选日历。复杂重复规则及冲突保留原数据，不强行覆盖。提醒来源可在“设置 → 提醒方式”切换；系统日历提醒不等同于时钟闹钟。", 13, Color.rgb(96,103,120), false);
        box.addView(note);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("系统日历同步").setView(box).setNegativeButton("取消", null)
                .setPositiveButton("保存并同步", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int mode = direction.getSelectedItemPosition();
            int index = source.getSelectedItemPosition();
            if (CalendarSyncPolicy.receives(mode) && index == 0) {
                Toast.makeText(this, "请选择要接入的系统日历", Toast.LENGTH_LONG).show(); return;
            }
            if (mode == CalendarSyncPolicy.BOTH && !choices.get(index - 1).writable) {
                Toast.makeText(this, "双向同步需要选择可写的系统日历", Toast.LENGTH_LONG).show(); return;
            }
            prefs.edit().putInt("calendar_sync_mode", mode).putLong("calendar_sync_source", index == 0 ? -1 : choices.get(index - 1).id).apply();
            dialog.dismiss(); syncAllToSystem();
        }));
        dialog.show();
    }

    /** 首次进入新版时先解释用途，再请求系统日历读写权限。 */
    private void requestCalendarPermissionIfNeeded() {
        if (SystemCalendarSync.hasPermission(this) || prefs.getBoolean("calendar_permission_asked", false)) return;
        new AlertDialog.Builder(this).setTitle("启用系统日历提醒")
                .setMessage("授权后，茶茶日历新增或修改的事项会同步写入手机系统日历，并由系统日历负责声音、震动、横幅和状态栏通知。拒绝后仍可正常使用本地日历。")
                .setNegativeButton("暂不启用", (dialog, which) -> prefs.edit().putBoolean("calendar_permission_asked", true).apply())
                .setPositiveButton("继续", (dialog, which) -> requestCalendarPermission()).show();
    }

    /** 调用安卓运行时权限界面申请日历读取和写入权限。 */
    private void requestCalendarPermission() {
        prefs.edit().putBoolean("calendar_permission_asked", true).apply();
        requestPermissions(new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR},
                SystemCalendarSync.PERMISSION_REQUEST);
    }

    /** 在后台把全部本地事项补同步到系统日历，避免数据库操作阻塞界面动画。 */
    private void syncAllToSystem() {
        if (!SystemCalendarSync.hasPermission(this)) { requestCalendarPermission(); return; }
        Toast.makeText(this, "正在按所选方式同步…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String received = SystemCalendarSync.receive(getApplicationContext(), store);
            int synced = 0, reminded = 0;
            if (CalendarSyncPolicy.sends(SystemCalendarSync.mode(this))) for (Event event : store.all()) {
                long systemId = SystemCalendarSync.syncStored(getApplicationContext(), store, event.id);
                if (systemId > 0) { synced++; if (SystemCalendarSync.hasReminder(this, systemId)) reminded++; }
            }
            int finalSynced = synced, finalReminded = reminded;
            LocalReminder.rebuild(getApplicationContext());
            runOnUiThread(() -> {
                refresh(); updateWidgets();
                String sent = CalendarSyncPolicy.sends(SystemCalendarSync.mode(this)) ? "关联系统日历 " + finalSynced + " 条" : "";
                if (LocalReminder.source(this) == LocalReminder.SYSTEM_CALENDAR && finalSynced > finalReminded)
                    sent += "；其中 " + (finalSynced - finalReminded) + " 条未确认写入提醒";
                Toast.makeText(this, received + (received.isEmpty() || sent.isEmpty() ? "" : "\n") + sent, Toast.LENGTH_LONG).show();
            });
        }, "补同步系统日历").start();
    }

    /** 在后台同步单条新增、编辑或恢复的事项，并保存系统返回的事件编号。 */
    private void syncOneToSystem(Event event, boolean showFailure) {
        if (!SystemCalendarSync.hasPermission(this)) {
            if (showFailure) Toast.makeText(this, "事项已保存在本地；授权系统日历后才能同步提醒。", Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            long systemId = SystemCalendarSync.syncStored(getApplicationContext(), store, event.id);
            event.systemEventId = systemId;
            boolean missingReminder = LocalReminder.source(this) == LocalReminder.SYSTEM_CALENDAR
                    && systemId > 0 && SystemCalendarSync.mode(this) != CalendarSyncPolicy.INBOUND
                    && !SystemCalendarSync.hasReminder(this, systemId);
            if (showFailure && (systemId < 0 || missingReminder)) runOnUiThread(() -> Toast.makeText(this,
                    systemId < 0 ? "事项已保存在本地，但没有找到可写的系统日历。" : "日程已写入系统日历，但未确认写入提醒；请检查该日历是否支持提醒。",
                    Toast.LENGTH_LONG).show());
        }, "同步单条系统日历事项").start();
    }

    /** 说明系统天气接口限制，并报告当前是否找到可打开的天气应用。 */
    private void showWeatherInfo() {
        String status = SystemWeatherBridge.findWeatherApp(this) == null ? "没有发现可打开的系统天气应用。" : "已发现系统天气应用，小组件会提供直达入口。";
        new AlertDialog.Builder(this).setTitle("天气来源").setMessage(status + "\n\nAndroid 没有统一的系统天气读取接口。本应用不会用高权限读取厂商私有数据；日历和时钟始终离线可用。").setPositiveButton("知道了", null).show();
    }

    /** 创建左侧标签、右侧输入控件的等高表单行，保证视觉对齐。 */
    private LinearLayout labeled(String label, View control) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setBaselineAligned(false);
        TextView name = text(label, 13, Color.rgb(96,103,120), false); name.setGravity(Gravity.CENTER_VERTICAL);
        if (control instanceof TextView) ((TextView) control).setGravity(Gravity.CENTER_VERTICAL);
        row.addView(name, new LinearLayout.LayoutParams(dp(118), dp(54)));
        row.addView(control, new LinearLayout.LayoutParams(0, dp(54), 1)); return row;
    }

    /** 创建文本与右侧开关垂直居中的统一设置行。 */
    private Switch settingsSwitch(String label, boolean checked) {
        Switch value = new Switch(this); value.setText(label); value.setChecked(checked);
        value.setGravity(Gravity.CENTER_VERTICAL); value.setPadding(dp(6), 0, dp(6), 0); return value;
    }

    /** 创建带下拉选项的选择控件。 */
    private Spinner spinner(String[] values) { Spinner s = new Spinner(this); s.setGravity(Gravity.CENTER_VERTICAL); s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values)); return s; }
    /** 创建工具栏使用的透明小按钮。 */
    private Button smallButton(String label) { Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextColor(ink(Color.rgb(60,68,86))); b.setBackgroundColor(Color.TRANSPARENT); b.setMinWidth(0); return b; }
    /** 创建文字控件，并一次性设置内容、字号、颜色和字重。 */
    private TextView text(String value, float size, int color, boolean bold) { TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(ink(color)); if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return t; }
    private int ink(int color) { return color == accent ? NightMode.accent(this, color) : NightMode.foreground(this, color); }
    /** 把与屏幕密度无关的尺寸转换为实际像素。 */
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    /** 把主色与白色混合，生成护眼的浅背景和选中底色。 */
    private int tint(int color, float amount) {
        if (nightApplied) return NightMode.blend(NightMode.BACKGROUND, color, amount);
        return Color.rgb(Math.round(255 - (255 - Color.red(color)) * amount), Math.round(255 - (255 - Color.green(color)) * amount), Math.round(255 - (255 - Color.blue(color)) * amount));
    }
    /** 把日期转换为完整中文年月日。 */
    private String formatDate(LocalDate d) { return d.getYear() + "年" + d.getMonthValue() + "月" + d.getDayOfMonth() + "日"; }
    /** 同时显示农历设定和本次对应的公历落点，帮助用户在保存前核对日期。 */
    private String formatLunarChoice(LunarDateUtils.LunarDate lunar, LocalDate solar) {
        return LunarDateUtils.format(lunar.month, lunar.day, lunar.leapMonth) + "（" + formatDate(solar) + "）";
    }

    /** 打开农历年、月、日滚轮；闰月由选中年份的民用农历规则自动加入月份列表。 */
    private void showLunarDatePicker(Button dateButton, LocalDate[] chosenSolar, LunarDateUtils.LunarDate[] chosenLunar) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(18), dp(4), dp(18), 0);
        LinearLayout wheels = new LinearLayout(this); wheels.setGravity(Gravity.CENTER);
        NumberPicker year = new NumberPicker(this); year.setMinValue(1901); year.setMaxValue(2100); year.setWrapSelectorWheel(false); year.setValue(Math.max(1901, Math.min(2100, chosenLunar[0].year)));
        NumberPicker month = new NumberPicker(this);
        NumberPicker day = new NumberPicker(this); day.setMinValue(1); day.setMaxValue(30); day.setValue(chosenLunar[0].day);
        // 月份数组使用负数代表闰月，例如负四表示“闰四月”；普通年份只有十二项。
        int[][] monthOptions = {lunarMonthOptions(year.getValue())};
        int preferredMonth = chosenLunar[0].leapMonth ? -chosenLunar[0].month : chosenLunar[0].month;
        configureLunarMonthPicker(month, monthOptions[0], preferredMonth);
        String[] days = new String[30]; for (int i=0;i<30;i++) days[i]=LunarDateUtils.dayName(i+1); day.setDisplayedValues(days);
        wheels.addView(year, new LinearLayout.LayoutParams(0, dp(180), 1)); wheels.addView(month, new LinearLayout.LayoutParams(0, dp(180), 1)); wheels.addView(day, new LinearLayout.LayoutParams(0, dp(180), 1));
        TextView leapInfo = text("", 12, Color.rgb(96,103,120), false); leapInfo.setGravity(Gravity.CENTER);
        updateLunarLeapInfo(leapInfo, year.getValue());
        year.setOnValueChangedListener((picker, oldYear, newYear) -> {
            int oldSelected = monthOptions[0][month.getValue()];
            monthOptions[0] = lunarMonthOptions(newYear);
            configureLunarMonthPicker(month, monthOptions[0], oldSelected);
            updateLunarLeapInfo(leapInfo, newYear);
        });
        box.addView(wheels); box.addView(leapInfo, new LinearLayout.LayoutParams(-1, dp(44)));
        new AlertDialog.Builder(this).setTitle("选择农历日期").setView(box).setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) -> {
            int signedMonth = monthOptions[0][month.getValue()]; boolean leapMonth = signedMonth < 0; int monthNumber = Math.abs(signedMonth);
            LocalDate solar = LunarDateUtils.toSolar(year.getValue(), monthNumber, day.getValue(), leapMonth);
            if (solar == null) { Toast.makeText(this, "这个农历月没有所选日号，请重新选择。", Toast.LENGTH_LONG).show(); return; }
            chosenSolar[0] = solar; chosenLunar[0] = new LunarDateUtils.LunarDate(year.getValue(), monthNumber, day.getValue(), leapMonth);
            dateButton.setText(formatLunarChoice(chosenLunar[0], chosenSolar[0]));
        }).show();
    }

    /** 生成指定农历年的月份顺序，并在正确位置自动插入负数表示的闰月。 */
    private int[] lunarMonthOptions(int lunarYear) {
        int leap = LunarDateUtils.leapMonthOfYear(lunarYear); int[] values = new int[leap == 0 ? 12 : 13]; int index = 0;
        for (int value = 1; value <= 12; value++) { values[index++] = value; if (value == leap) values[index++] = -value; }
        return values;
    }

    /** 把月份数组应用到滚轮；原来选择的闰月在新年份不存在时自动回到同名普通月份。 */
    private void configureLunarMonthPicker(NumberPicker picker, int[] values, int preferredMonth) {
        String[] labels = new String[values.length]; int selectedIndex = 0;
        for (int index = 0; index < values.length; index++) {
            int value = values[index]; labels[index] = (value < 0 ? "闰" : "") + LunarDateUtils.monthName(Math.abs(value));
            if (value == preferredMonth || (preferredMonth < 0 && value == -preferredMonth)) selectedIndex = index;
        }
        picker.setDisplayedValues(null); picker.setMinValue(0); picker.setMaxValue(values.length - 1); picker.setDisplayedValues(labels); picker.setValue(selectedIndex); picker.setWrapSelectorWheel(true);
    }

    /** 在滚轮下方说明系统自动识别出的闰月，避免用户把公历闰年和农历闰月混淆。 */
    private void updateLunarLeapInfo(TextView target, int lunarYear) {
        int leap = LunarDateUtils.leapMonthOfYear(lunarYear);
        target.setText(leap == 0 ? lunarYear + "农历年没有闰月" : lunarYear + "农历年自动识别：闰" + LunarDateUtils.monthName(leap));
    }
    /** 把待办时间统一格式化为二十四小时制的时分。 */
    private String formatTime(LocalTime time) { return String.format(Locale.CHINA, "%02d:%02d", time.getHour(), time.getMinute()); }
    /** 把甘特计划时刻统一显示为中文日期和二十四小时制时间。 */
    private String formatDateTime(LocalDateTime value) { return formatDate(value.toLocalDate()) + "  " + formatTime(value.toLocalTime()); }

    /** 依次选择甘特计划的公历日期和分钟精度时间，并把结果写回按钮。 */
    private void showDateTimePicker(Button button, LocalDateTime[] value, Runnable afterChange) {
        LocalDateTime current = value[0];
        new DatePickerDialog(this, (datePicker, year, month, day) ->
                new TimePickerDialog(this, (timePicker, hour, minute) -> {
                    value[0] = LocalDateTime.of(year, month + 1, day, hour, minute);
                    button.setText(formatDateTime(value[0]));
                    if (afterChange != null) afterChange.run();
                }, current.getHour(), current.getMinute(), true).show(),
                current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth()).show();
    }
    /** 用户修改数据后主动刷新全部桌面小组件。 */
    private void updateWidgets() { CalendarWidgetProvider.invalidateLists(this); CalendarWidgetProvider.refreshAll(this); }

    /**
     * 下半区事项列表适配器。
     * 每一行左侧显示名称、重复规则、日期、类型和提前显示规则，右侧显示倒计时。
     */
    private static final class EventAdapter extends ArrayAdapter<Event> {
        /** 当前主题主色；换色保存后会重建页面和适配器。 */
        private final int accent;
        /** 待办勾选状态变化时通知主页面更新数据库和系统日历。 */
        interface CompletionListener { void onChanged(Event event, LocalDate occurrence, boolean completed); }
        /** 创建文字和尺寸时需要的页面对象。 */
        private final Activity activity;
        /** 把勾选事件传回主页面的回调。 */
        private final CompletionListener completionListener;
        /** 当前列表计算倒计时所使用的基准日期。 */
        private LocalDate anchor = LocalDate.now();
        /** 为真时显示待办选择框；普通日程和月历下半区不显示。 */
        private boolean todoMode;
        /** 创建适配器并交给父类管理初始数据。 */
        EventAdapter(Activity a, List<Event> e, CompletionListener listener, int accent) {
            super(a, android.R.layout.simple_list_item_1, e); activity = a; completionListener = listener; this.accent = accent;
        }
        /** 切换待办专用行样式，并要求列表立即重绘。 */
        void setTodoMode(boolean enabled) { todoMode = enabled; notifyDataSetChanged(); }
        /** 更换全部列表数据，同时更新倒计时基准日期。 */
        void replace(List<Event> items, LocalDate value) { anchor = value; clear(); addAll(items); notifyDataSetChanged(); }
        /** 获取或复用一张事项卡片，并把当前位置的数据填入左右文字区域。 */
        @Override public View getView(int position, View convert, ViewGroup parent) {
            LinearLayout row = convert instanceof LinearLayout ? (LinearLayout) convert : createRow();
            Event e = getItem(position); LocalDate next = e.nextDate(anchor); long days = e.daysUntil(anchor);
            // 动画用数据库编号确认当前视图是否仍代表原事项，避免滚动复用后闪到其他行。
            row.setTag(e.id);
            CheckBox completed = (CheckBox) row.getChildAt(0);
            LinearLayout information = (LinearLayout) row.getChildAt(1);
            TextView title = (TextView) information.getChildAt(0);
            TextView date = (TextView) information.getChildAt(1);
            TextView rules = (TextView) information.getChildAt(2);
            TextView countdown = (TextView) row.getChildAt(2);
            completed.setOnCheckedChangeListener(null);
            completed.setVisibility(e.supportsCompletion() ? View.VISIBLE : View.GONE);
            boolean done = e.isCompletedOn(LocalDate.now());
            completed.setChecked(done);
            completed.setOnCheckedChangeListener((button, checked) -> completionListener.onChanged(e, next, checked));
            String timePart = e.timeLabel().isEmpty() ? "" : "  " + e.timeLabel();
            boolean overdue = e.supportsCompletion() && !e.completed && e.isOverdue();
            // 第一行只放名称，复用行时复位滚动，防止沿用上一条事项的滚动位置。
            title.setSelected(false); title.setText(e.title); title.setSelected(true);
            date.setText(e.displayDate(next) + timePart);
            rules.setText(e.repeatLabel() + "·" + e.type + "·" + e.visibilityLabel());
            countdown.setText(done ? "已完成" : overdue ? "已过期" : days == 0 ? (e.timeLabel().isEmpty() ? "今天" : e.timeLabel()) : days > 0 ? days + " 天后" : "已过 " + (-days) + " 天");
            int mainColor = NightMode.foreground(activity, done ? Color.rgb(145,148,156) : overdue ? Color.rgb(210,55,67) : Color.rgb(25,28,35));
            title.setTextColor(mainColor); date.setTextColor(mainColor); rules.setTextColor(mainColor);
            countdown.setTextColor(done || overdue ? mainColor : NightMode.accent(activity, accent));
            row.setAlpha(done ? .68f : 1f);
            GradientDrawable background = new GradientDrawable(); background.setColor(NightMode.isNight(activity) ? NightMode.SURFACE : done ? Color.rgb(237,238,241) : Color.WHITE);
            background.setCornerRadius(dp(16)); background.setStroke(dp(1), NightMode.border(activity, Color.rgb(225,227,234))); row.setBackground(background);
            return row;
        }
        /** 创建一张新的白色圆角事项卡片。后续滚动时会复用它以降低内存开销。 */
        private LinearLayout createRow() {
            LinearLayout row = new LinearLayout(activity); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(16), dp(8), dp(16), dp(8));
            GradientDrawable bg = new GradientDrawable(); bg.setColor(NightMode.surface(activity)); bg.setCornerRadius(dp(16)); bg.setStroke(dp(1), NightMode.border(activity, Color.rgb(233,235,242))); row.setBackground(bg);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(82)); rp.setMargins(0, dp(4), 0, dp(4)); row.setLayoutParams(rp);
            CheckBox box = new CheckBox(activity); box.setButtonTintList(android.content.res.ColorStateList.valueOf(accent));
            // 不抢占列表行焦点：点选择框正常勾选，点行内其他位置查看详情，长按仍触发删除。
            box.setFocusable(false); box.setFocusableInTouchMode(false); box.setClickable(true);
            row.addView(box, new LinearLayout.LayoutParams(dp(42), -1));
            // 保留八十二单位卡片高度、外观和右侧倒计时，只把左侧可用空间拆成三行。
            LinearLayout information = new LinearLayout(activity); information.setOrientation(LinearLayout.VERTICAL);
            row.addView(information, new LinearLayout.LayoutParams(0, -1, 1));
            TextView title = new TextView(activity); title.setGravity(Gravity.CENTER_VERTICAL); title.setIncludeFontPadding(false);
            title.setTextSize(Math.min(16f, dp(21) / activity.getResources().getDisplayMetrics().scaledDensity));
            title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); title.setSingleLine(true);
            // 原生跑马灯仅在文字溢出且控件可见时绘制；失去窗口焦点或离屏由系统停止。
            title.setEllipsize(TextUtils.TruncateAt.MARQUEE); title.setMarqueeRepeatLimit(-1);
            title.setFocusable(false); title.setClickable(false); title.setLongClickable(false);
            information.addView(title, new LinearLayout.LayoutParams(-1, 0, 24));
            for (int i = 0; i < 2; i++) {
                TextView detail = new TextView(activity); detail.setGravity(Gravity.CENTER_VERTICAL); detail.setIncludeFontPadding(false);
                detail.setMaxLines(1); detail.setEllipsize(TextUtils.TruncateAt.END);
                // 日期和规则以十三号字为上限，按实际行宽缩小，避免挤占名称或待办勾选框。
                detail.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, TypedValue.COMPLEX_UNIT_SP);
                information.addView(detail, new LinearLayout.LayoutParams(-1, 0, 21));
            }
            TextView c = new TextView(activity); c.setTextSize(18); c.setTextColor(accent); c.setTypeface(Typeface.DEFAULT,Typeface.BOLD); c.setGravity(Gravity.CENTER);
            row.addView(c, new LinearLayout.LayoutParams(dp(86),-1)); return row;
        }
        /** 把与屏幕密度无关的尺寸转换为实际像素。 */
        private int dp(float v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }
    }
}
