package com.dianshi.catalog.search;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.dianshi.catalog.domain.Teacher;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 教师索引同步（elasticsearch-java）：索引 teacher_index，文档 id = teacherNo。
 * <ul>
 *   <li>仅 APPROVED 教师入索引；非 APPROVED 调用直接忽略；</li>
 *   <li>ES 不可用时只记 warn 日志，不阻断审核/到期扫描等业务主流程；</li>
 *   <li>连接地址由 {@code dianshi.es.hosts} 配置（逗号分隔，默认 http://localhost:9200）。</li>
 * </ul>
 */
@Component
public class ElasticsearchTeacherIndex implements TeacherIndexPort {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchTeacherIndex.class);
    static final String INDEX = "teacher_index";

    private final ElasticsearchClient client;

    public ElasticsearchTeacherIndex(
            @Value("${dianshi.es.hosts:http://localhost:9200}") String hosts) {
        HttpHost[] parsedHosts = Arrays.stream(hosts.split(","))
                .map(String::trim)
                .filter(host -> !host.isEmpty())
                .map(HttpHost::create)
                .toArray(HttpHost[]::new);
        RestClient restClient = RestClient.builder(parsedHosts).build();
        this.client = new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper()));
    }

    @Override
    public void indexTeacher(Teacher teacher) {
        if (teacher == null || teacher.verifyStatus() != Teacher.VerifyStatus.APPROVED) {
            return;
        }
        try {
            ensureIndex();
            client.index(index -> index.index(INDEX).id(teacher.teacherNo()).document(toDocument(teacher)));
        } catch (Exception e) {
            log.warn("教师索引同步失败（不影响业务主流程）teacherNo={}", teacher.teacherNo(), e);
        }
    }

    @Override
    public void removeTeacher(String teacherNo) {
        try {
            client.delete(delete -> delete.index(INDEX).id(teacherNo));
        } catch (ElasticsearchException e) {
            if (e.status() != 404) {
                log.warn("教师索引删除失败（不影响业务主流程）teacherNo={} status={}", teacherNo, e.status(), e);
            }
        } catch (Exception e) {
            log.warn("教师索引删除失败（不影响业务主流程）teacherNo={}", teacherNo, e);
        }
    }

    @Override
    public void downweightTeacher(String teacherNo) {
        try {
            client.update(update -> update.index(INDEX).id(teacherNo)
                    .doc(java.util.Map.of("downweighted", true)), Map.class);
        } catch (ElasticsearchException e) {
            if (e.status() != 404) {
                log.warn("教师降权失败（不影响业务主流程）teacherNo={} status={}", teacherNo, e.status(), e);
            }
        } catch (Exception e) {
            log.warn("教师降权失败（不影响业务主流程）teacherNo={}", teacherNo, e);
        }
    }

    /** location 需 geo_point 映射才能支撑后续空间检索；并发建索引的 already_exists 冲突忽略。 */
    private void ensureIndex() throws IOException {
        if (client.indices().exists(exists -> exists.index(INDEX)).value()) {
            return;
        }
        try {
            client.indices().create(create -> create.index(INDEX)
                    .mappings(mappings -> mappings
                            .properties("location", property -> property.geoPoint(geoPoint -> geoPoint))
                            .properties("displayName", property -> property.keyword(keyword -> keyword))
                            .properties("teacherNo", property -> property.keyword(keyword -> keyword))
                            .properties("verifyStatus", property -> property.keyword(keyword -> keyword))));
        } catch (ElasticsearchException e) {
            if (e.status() != 400) {
                throw e;
            }
        }
    }

    private static Map<String, Object> toDocument(Teacher teacher) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("teacherNo", teacher.teacherNo());
        document.put("displayName", teacher.displayName());
        document.put("subjectCodes", teacher.subjectCodes());
        document.put("gradeBand", teacher.gradeBand());
        document.put("styleTags", teacher.styleTags());
        document.put("teachYears", teacher.teachYears());
        document.put("pricePerLesson", teacher.pricePerLesson());
        document.put("onlineEnabled", teacher.onlineEnabled());
        document.put("radiusM", teacher.radiusM());
        document.put("creditScore", teacher.creditScore());
        document.put("verifyStatus", teacher.verifyStatus() == null ? null : teacher.verifyStatus().name());
        if (teacher.baseLat() != null && teacher.baseLon() != null) {
            document.put("location", Map.of("lat", teacher.baseLat(), "lon", teacher.baseLon()));
        }
        document.put("feeTier", teacher.feeTier());
        document.put("status", teacher.status());
        return document;
    }
}
