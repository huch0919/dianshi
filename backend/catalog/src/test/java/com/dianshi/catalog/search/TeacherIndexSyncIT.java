package com.dianshi.catalog.search;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.dianshi.catalog.domain.Teacher;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * T023：教师 ES 索引同步验收。连接本地 ES（Docker Compose 栈，宿主机 9200 直连），
 * 由 CI_ES_HOST 环境变量门控（总验证命令会设 CI_ES_HOST=localhost）。
 */
@EnabledIfEnvironmentVariable(named = "CI_ES_HOST", matches = ".+")
class TeacherIndexSyncIT {

    static final String INDEX = "teacher_index";

    static ElasticsearchTeacherIndex sync;
    static ElasticsearchClient client;

    static String teacherNoIndexed;
    static String teacherNoRemoved;
    static String teacherNoPending;

    @BeforeAll
    static void setUp() {
        String host = System.getenv("CI_ES_HOST");
        sync = new ElasticsearchTeacherIndex("http://" + host + ":9200");
        RestClient restClient = RestClient.builder(HttpHost.create("http://" + host + ":9200")).build();
        client = new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper()));
    }

    @AfterEach
    void cleanIndexedDocuments() {
        if (teacherNoIndexed != null) {
            sync.removeTeacher(teacherNoIndexed);
            teacherNoIndexed = null;
        }
        if (teacherNoRemoved != null) {
            teacherNoRemoved = null;
        }
        if (teacherNoPending != null) {
            teacherNoPending = null;
        }
    }

    @Test
    void indexTeacherWritesDocumentWithExpectedFields() throws IOException {
        teacherNoIndexed = "T-IT-" + Long.toUnsignedString(System.nanoTime());
        Teacher teacher = approvedTeacher(teacherNoIndexed);

        sync.indexTeacher(teacher);
        refresh();

        Map<String, Object> doc = client.get(get -> get.index(INDEX).id(teacherNoIndexed), Map.class).source();
        assertThat(doc).isNotNull();
        assertThat(doc.get("teacherNo")).isEqualTo(teacherNoIndexed);
        assertThat(doc.get("displayName")).isEqualTo("编程猫老师");
        assertThat(doc.get("verifyStatus")).isEqualTo("APPROVED");
        assertThat(doc.get("gradeBand")).isEqualTo("JUNIOR");
        assertThat(((Number) doc.get("pricePerLesson")).longValue()).isEqualTo(15000L);
        assertThat(((Number) doc.get("teachYears")).intValue()).isEqualTo(5);
        assertThat(doc.get("onlineEnabled")).isEqualTo(Boolean.TRUE);
        assertThat(((Number) doc.get("radiusM")).intValue()).isEqualTo(5000);
        assertThat(((Number) doc.get("creditScore")).intValue()).isEqualTo(720);
        assertThat(doc.get("feeTier")).isEqualTo("T2");
        assertThat(doc.get("status")).isEqualTo("ACTIVE");

        @SuppressWarnings("unchecked")
        List<String> subjectCodes = (List<String>) doc.get("subjectCodes");
        assertThat(subjectCodes).containsExactly("MATH_K12", "PHYSICS_K12");

        @SuppressWarnings("unchecked")
        Map<String, Object> location = (Map<String, Object>) doc.get("location");
        assertThat(location).isNotNull();
        assertThat(((Number) location.get("lat")).doubleValue()).isCloseTo(31.2304, within(0.0001));
        assertThat(((Number) location.get("lon")).doubleValue()).isCloseTo(121.4737, within(0.0001));
    }

    @Test
    void removeTeacherDeletesDocument() throws IOException {
        teacherNoRemoved = "T-IT-" + Long.toUnsignedString(System.nanoTime());

        sync.indexTeacher(approvedTeacher(teacherNoRemoved));
        refresh();
        assertThat(client.get(get -> get.index(INDEX).id(teacherNoRemoved), Map.class).found()).isTrue();

        sync.removeTeacher(teacherNoRemoved);
        refresh();
        assertThat(client.get(get -> get.index(INDEX).id(teacherNoRemoved), Map.class).found())
                .as("removeTeacher 后必须零命中")
                .isFalse();
    }

    @Test
    void nonApprovedTeacherIsNotIndexed() throws IOException {
        teacherNoPending = "T-IT-" + Long.toUnsignedString(System.nanoTime());
        Teacher pending = new Teacher(teacherNoPending, 4242L, "待审老师", "PERSON-REF-4242",
                List.of("MATH_K12"), "PRIMARY", List.of(), 2, Teacher.VerifyStatus.PENDING,
                null, null, 8000L, false, 1000, 39.9042, 116.4074, 600, "T1",
                List.of(), "ACTIVE", 0);

        sync.indexTeacher(pending);
        refresh();

        assertThat(client.get(get -> get.index(INDEX).id(teacherNoPending), Map.class).found())
                .as("非 APPROVED 教师不得入索引")
                .isFalse();
    }

    // ---------------------------------------------------------------- helpers

    private static void refresh() throws IOException {
        client.indices().refresh(refresh -> refresh.index(INDEX));
    }

    private static Teacher approvedTeacher(String teacherNo) {
        return new Teacher(teacherNo, 4242L, "编程猫老师", "PERSON-REF-4242",
                List.of("MATH_K12", "PHYSICS_K12"), "JUNIOR", List.of("耐心", "启发式"), 5,
                Teacher.VerifyStatus.APPROVED, Instant.parse("2026-01-01T00:00:00Z"),
                LocalDate.of(2027, 6, 30), 15000L, true, 5000, 31.2304, 121.4737,
                720, "T2", List.of(), "ACTIVE", 0);
    }
}
