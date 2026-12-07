package com.dianshi.matching.recall;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;

/**
 * 就近检索几何工具（T078，FR-031）：球面距离（haversine，WGS84 平均半径）与教师 radius_m 过滤。
 * <p>
 * ES 召回已用 {@code geo_distance} 预筛并直接返回 distanceMeters；本类提供：
 * <ul>
 *   <li>{@link #distanceMeters}：两点球面距离（米），与地图测距误差远小于 5%；</li>
 *   <li>{@link #withinRadius}：教师 {@code radius_m} 为空视为不限，否则距离必须 ≤ 半径；</li>
 *   <li>{@link #nearby}：给定起点与候选坐标点，过滤超出各自半径的教师并输出 distanceMeters
 *       （超出半径零命中）。</li>
 * </ul>
 */
public final class GeoRecall {

    /** WGS84 平均地球半径（米）。 */
    private static final double EARTH_RADIUS_M = 6_371_008.8;

    private GeoRecall() {
    }

    /** 两点球面距离（米）。 */
    public static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double deltaPhi = Math.toRadians(lat2 - lat1);
        double deltaLambda = Math.toRadians(lon2 - lon1);
        double a = Math.sin(deltaPhi / 2) * Math.sin(deltaPhi / 2)
                + Math.cos(phi1) * Math.cos(phi2)
                * Math.sin(deltaLambda / 2) * Math.sin(deltaLambda / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** 教师服务半径过滤：radiusM 为空视为不限。 */
    public static boolean withinRadius(double distanceMeters, Integer radiusM) {
        return radiusM == null || distanceMeters <= radiusM;
    }

    /**
     * 候选点（教师基准点 + 服务半径）。
     *
     * @param teacherNo 教师业务编号
     * @param lat       基准点纬度
     * @param lon       基准点经度
     * @param radiusM   服务半径（米，可空 = 不限）
     */
    public record CandidatePoint(String teacherNo, double lat, double lon, Integer radiusM) {
    }

    /**
     * 附近候选：计算距离并按 radius_m 过滤，输出距离（米，四舍五入）。
     * 超出教师半径或坐标非法的候选不返回（零命中）。
     */
    public static List<RecalledTeacher> nearby(double originLat, double originLon,
                                               List<CandidatePoint> candidates,
                                               Integer fallbackRadiusM) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<RecalledTeacher> hits = new ArrayList<>();
        for (CandidatePoint candidate : candidates) {
            OptionalDouble distance = distanceIfValid(originLat, originLon, candidate.lat(), candidate.lon());
            if (distance.isEmpty()) {
                continue;
            }
            int radius = candidate.radiusM() != null ? candidate.radiusM()
                    : (fallbackRadiusM != null ? fallbackRadiusM : Integer.MAX_VALUE);
            if (withinRadius(distance.getAsDouble(), radius)) {
                hits.add(new RecalledTeacher(candidate.teacherNo(), (int) Math.round(distance.getAsDouble())));
            }
        }
        return hits;
    }

    private static OptionalDouble distanceIfValid(double lat1, double lon1, double lat2, double lon2) {
        if (!valid(lat1, lon1) || !valid(lat2, lon2)) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(distanceMeters(lat1, lon1, lat2, lon2));
    }

    private static boolean valid(double lat, double lon) {
        return lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }
}
