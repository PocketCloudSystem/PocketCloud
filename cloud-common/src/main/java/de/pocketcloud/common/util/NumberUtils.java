package de.pocketcloud.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class NumberUtils {

    public static float formatNumber(float number, int precision) {
        BigDecimal bd = BigDecimal.valueOf(number).setScale(precision, RoundingMode.HALF_UP);
        return bd.floatValue();
    }

    public static float formatNumber(float number) {
        return formatNumber(number, 0);
    }

    public static double formatNumber(double number, int precision) {
        BigDecimal bd = BigDecimal.valueOf(number).setScale(precision, RoundingMode.HALF_UP);
        return bd.doubleValue();
    }

    public static double formatNumber(double number) {
        return formatNumber(number, 0);
    }
}