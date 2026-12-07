package com.dianshi.matching.recall;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * T078 验收：超出 radius_m 的教师零命中；distanceMeters 与地图测距误差 < 5%。
 */
class GeoRecallTest {

    private static final double LAT = 39.9042;
    private static final double LON = 116.4074;

    @Test
    @DisplayName("两点球面距离与地图测距误差 < 5%（1 纬度 ≈ 111.2km）")
    void distanceAccuracyWithinFivePercent() {
        double oneDegreeLatitude = GeoRecall.distanceMeters(0, 0, 1, 0);
        assertThat(oneDegreeLatitude).isCloseTo(111_194.9, within(111_194.9 * 0.05));

        // 东京—北京 约 2100km（地图值 ±5%）
        double beijingTokyo = GeoRecall.distanceMeters(39.9042, 116.4074, 35.6762, 139.6503);
        assertThat(beijingTokyo).isCloseTo(2_100_000, within(2_100_000 * 0.05));
    }

    @Test
    @DisplayName("超出教师 radius_m 零命中，半径内命中并输出距离")
    void radiusFilterDropsOutOfRangeTeachers() {
        GeoRecall.CandidatePoint near = new GeoRecall.CandidatePoint("T-NEAR", LAT + 0.01, LON, 1500);
        GeoRecall.CandidatePoint far = new GeoRecall.CandidatePoint("T-FAR", LAT + 0.05, LON, 1500);
        GeoRecall.CandidatePoint unlimited = new GeoRecall.CandidatePoint("T-ANY", LAT + 0.05, LON, null);

        List<RecalledTeacher> hits = GeoRecall.nearby(LAT, LON, List.of(near, far, unlimited), null);

        assertThat(hits).extracting(RecalledTeacher::teacherNo)
                .as("far 超出 1500m 半径零命中；unlimited（radius 空）保留")
                .containsExactly("T-NEAR", "T-ANY");
        assertThat(hits.get(0).distanceMeters()).isBetween(1000, 1200);
        assertThat(hits.get(1).distanceMeters()).isBetween(5000, 6000);
    }

    @Test
    @DisplayName("候选 radius 为空时回落到调用方半径；非法坐标跳过")
    void fallbackRadiusAndInvalidCoordinates() {
        GeoRecall.CandidatePoint noRadius = new GeoRecall.CandidatePoint("T-1", LAT + 0.05, LON, null);
        GeoRecall.CandidatePoint invalid = new GeoRecall.CandidatePoint("T-BAD", 200, LON, null);

        assertThat(GeoRecall.nearby(LAT, LON, List.of(noRadius, invalid), 1000))
                .as("回落 1000m 半径后 5.5km 候选不命中，非法坐标跳过").isEmpty();
        assertThat(GeoRecall.nearby(LAT, LON, List.of(noRadius, invalid), 6000))
                .extracting(RecalledTeacher::teacherNo).containsExactly("T-1");
    }
}
