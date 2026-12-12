package com.liangledecha.chachacalendar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.nlf.calendar.Solar;

/**
 * 传统节日、公历节日与二十四节气的离线计算工具。
 *
 * <p>节日名称只依赖日期，二十四节气使用 lunar-java 的离线节气表计算，
 * 不需要网络。法定放假和补班属于每年政策安排，由 {@link HolidayRepository} 负责。</p>
 */
public final class CalendarCultureUtils {
    /** 工具类不需要创建对象。 */
    private CalendarCultureUtils() { }

    /** 返回某一天的固定公历节日和传统农历节日，可能同时包含两项。 */
    public static List<String> festivalNames(LocalDate date) {
        ArrayList<String> names = new ArrayList<>();
        int month = date.getMonthValue(), day = date.getDayOfMonth();
        if (month == 1 && day == 1) names.add("元旦");
        if (month == 3 && day == 8) names.add("妇女节");
        if (month == 5 && day == 1) names.add("劳动节");
        if (month == 5 && day == 4) names.add("青年节");
        if (month == 6 && day == 1) names.add("儿童节");
        if (month == 9 && day == 10) names.add("教师节");
        if (month == 10 && day == 1) names.add("国庆节");

        LunarDateUtils.LunarDate lunar = LunarDateUtils.fromSolar(date);
        if (!lunar.leapMonth) {
            if (lunar.month == 1 && lunar.day == 1) names.add("春节");
            if (lunar.month == 1 && lunar.day == 15) names.add("元宵节");
            if (lunar.month == 5 && lunar.day == 5) names.add("端午节");
            if (lunar.month == 7 && lunar.day == 7) names.add("七夕");
            if (lunar.month == 7 && lunar.day == 15) names.add("中元节");
            if (lunar.month == 8 && lunar.day == 15) names.add("中秋节");
            if (lunar.month == 9 && lunar.day == 9) names.add("重阳节");
            if (lunar.month == 12 && lunar.day == 8) names.add("腊八节");
            LunarDateUtils.LunarDate tomorrow = LunarDateUtils.fromSolar(date.plusDays(1));
            if (lunar.month == 12 && tomorrow.month == 1 && tomorrow.day == 1) names.add("除夕");
        }
        return names;
    }

    /** 返回某天对应的节气名称；不是节气时返回空。 */
    public static String solarTerm(LocalDate date) {
        if (date == null || date.getYear() < 1900 || date.getYear() > 2100) return "";
        // 旧实现用固定回归年分钟数近似，临界节气（例如 2027-01-05 小寒）
        // 会因时刻跨过北京时间零点而偏到下一天。lunar-java 已内置离线节气表，
        // 与农历换算共用同一套历法数据，直接按民用日期取值可避免重复近似。
        return Solar.fromYmd(date.getYear(), date.getMonthValue(), date.getDayOfMonth())
                .getLunar().getJieQi();
    }
}
