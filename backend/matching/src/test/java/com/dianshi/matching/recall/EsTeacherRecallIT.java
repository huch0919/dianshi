package com.dianshi.matching.recall;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.search.ElasticsearchTeacherIndex;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T033 教师召回验收。连接本地 ES（Docker Compose 栈，宿主机 9200 直连），
 * 由 CI_ES_HOST 环境变量门控（总验证命令会设 CI_ES_HOST=127.0.0.1）。
 * <p>
 * 直接灌 4 个文档（线上数学、线下数学超半径、线下数学半径内、APPROVED 但 status=FROZEN），
 * 断言：ONLINE 档案不返回仅线下教师；locationHint 坐标下超 radius_m 教师被过滤；
 * 返回项含 distanceMeters；FROZEN 不进入候选。
 * <b>@AfterAll 按 id 删除全部测试文档，避免污染 M1 E2E 数据。</b>
 */
@EnabledIfEnvironmentVariable(named = "CI_ES_HOST", matches = ".+")
class EsTeacherRecallIT {

    static final String INDEX = "teacher_index";

    static EsTeacherRecall recall;
    static ElasticsearchTeacherIndex sync;
    static ElasticsearchClient client;
    static final List<String> createdTeacherNos = new ArrayList<>();

    static String onlineNo;
    static String farNo;
    static String nearNo;
    static String frozenNo;

    @BeforeAll
    static void setUp() throws IOException {
        String endpoint = "http://" + System.getenv("CI_ES_HOST") + ":9200";
        recall = new EsTeacherRecall(endpoint);
        sync = new ElasticsearchTeacherIndex(endpoint);
        RestClient restClient = RestClient.builder(HttpHost.create(endpoint)).build();
        client = new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper()));

        onlineNo = seedTeacher("T-IT-MATCH-ON-", "线上数学老师", true, null, null, null, "ACTIVE");
        farNo = seedTeacher("T-IT-MATCH-FAR-", "超半径线下老师", false, 31.2600, 121.5000, 1000, "ACTIVE");
        nearNo = seedTeacher("T-IT-MATCH-NEAR-", "半径内线下老师", false, 31.2350, 121.4800, 5000, "ACTIVE");
        frozenNo = seedTeacher("T-IT-MATCH-FROZEN-", "冻结线上老师", true, null, null, null, "FROZEN");
        refresh();
    }

    @AfterAll
    static void cleanTestDocuments() {
        // 按文档 id 清理，避免污染 M1 E2E 与契约测试数据
        for (String teacherNo : createdTeacherNos) {
            try {
                client.delete(delete -> delete.index(INDEX).id(teacherNo));
            } catch (IOException ignored) {
                // 清理失败不阻断测试收尾
            }
        }
        createdTeacherNos.clear();
    }

    @Test
    void onlineDemandExcludesOfflineOnlyTeachers() {
        List<RecalledTeacher> candidates = recall.recall(onlineQuery(null));

        assertThat(noOf(candidates)).contains(onlineNo);
        assertThat(noOf(candidates)).as("ONLINE 档案不返回仅线下教师")
                .doesNotContain(nearNo, farNo);
        assertThat(noOf(candidates)).as("FROZEN 不进入候选").doesNotContain(frozenNo);

        RecalledTeacher online = candidates.stream()
                .filter(item -> item.teacherNo().equals(onlineNo)).findFirst().orElseThrow();
        assertThat(online.distanceMeters()).as("无地理提示时无距离值").isNull();
    }

    @Test
    void offlineDemandWithCoordinatesFiltersTeacherBeyondOwnRadius() {
        List<RecalledTeacher> candidates = recall.recall(offlineQuery("31.2304,121.4737", null));

        assertThat(noOf(candidates)).contains(nearNo);
        assertThat(noOf(candidates)).as("locationHint 坐标下超 radius_m 教师被过滤（距离≈4km > 半径 1000m）")
                .doesNotContain(farNo);
        assertThat(noOf(candidates)).as("线下档案不返回无基准点的线上教师").doesNotContain(onlineNo);
        assertThat(noOf(candidates)).as("FROZEN 不进入候选").doesNotContain(frozenNo);

        RecalledTeacher near = candidates.stream()
                .filter(item -> item.teacherNo().equals(nearNo)).findFirst().orElseThrow();
        assertThat(near.distanceMeters()).as("返回项含 distanceMeters").isNotNull();
        assertThat(near.distanceMeters()).isStrictlyBetween(0, 5000);
    }

    @Test
    void eitherDemandWithoutCoordinateHintSkipsGeoFiltering() {
        List<RecalledTeacher> candidates = recall.recall(
                new RecallQuery("JUNIOR", List.of("MATH_K12"), "EITHER", 10000, 20000, null, null));

        assertThat(noOf(candidates)).contains(onlineNo, nearNo, farNo);
        assertThat(noOf(candidates)).doesNotContain(frozenNo);
    }

    @Test
    void collectStatsCountsEliminationsPerCondition() {
        // 半径约束 1000m：far（≈4km）被距离淘汰；线上老师无基准点被模式淘汰
        RecallStats stats = recall.collectStats(offlineQuery("31.2304,121.4737", 1000));

        assertThat(stats.eliminatedByDistance()).as("超半径教师计入距离淘汰").isGreaterThanOrEqualTo(1);
        assertThat(stats.eliminatedByOnline()).as("无基准点教师计入模式淘汰").isGreaterThanOrEqualTo(1);
        assertThat(stats.total()).as("全条件命中至少包含半径内教师").isGreaterThanOrEqualTo(1);
    }

    // ---------------------------------------------------------------- fixtures

    private static RecallQuery onlineQuery(Integer radiusMeters) {
        return new RecallQuery("JUNIOR", List.of("MATH_K12"), "ONLINE", 10000, 20000, radiusMeters, null);
    }

    private static RecallQuery offlineQuery(String locationHint, Integer radiusMeters) {
        return new RecallQuery("JUNIOR", List.of("MATH_K12"), "OFFLINE", 10000, 20000, radiusMeters, locationHint);
    }

    private static List<String> noOf(List<RecalledTeacher> candidates) {
        return candidates.stream().map(RecalledTeacher::teacherNo).toList();
    }

    private static String seedTeacher(String prefix, String displayName, boolean onlineEnabled,
                                      Double baseLat, Double baseLon, Integer radiusM, String status) throws IOException {
        String teacherNo = prefix + Long.toUnsignedString(System.nanoTime());
        Teacher teacher = new Teacher(teacherNo, 4300L, displayName, "PERSON-REF-4300",
                List.of("MATH_K12"), "JUNIOR", List.of("耐心"), 5, Teacher.VerifyStatus.APPROVED,
                Instant.parse("2026-01-01T00:00:00Z"), LocalDate.of(2027, 6, 30), 15000L,
                onlineEnabled, radiusM, baseLat, baseLon, 700, "T2",
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                status, 0);
        sync.indexTeacher(teacher);
        createdTeacherNos.add(teacherNo);
        return teacherNo;
    }

    private static void refresh() throws IOException {
        client.indices().refresh(refresh -> refresh.index(INDEX));
    }
}
