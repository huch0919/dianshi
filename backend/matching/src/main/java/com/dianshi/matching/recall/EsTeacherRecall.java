package com.dianshi.matching.recall;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.DistanceUnit;
import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.aggregations.Aggregate;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.json.JsonData;
import co.elastic.clients.json.jackson.JacksonJsonpMapper;
import co.elastic.clients.transport.rest_client.RestClientTransport;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.apache.http.HttpHost;
import org.elasticsearch.client.RestClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 教师召回（T033）：查询 teacher_index（≤50 条），过滤 verifyStatus=APPROVED、
 * status=ACTIVE、gradeBand 同学段；weakSubjects 对 subjectCodes.keyword 取 should
 * terms（minimum_should_match=1）；mode ONLINE → onlineEnabled、OFFLINE → location
 * exists、EITHER → 不过滤；预算 pricePerLesson ∈ [budgetMin, budgetMax]。
 * <p>
 * 地理约束仅在 OFFLINE（及 EITHER）且 locationHint 可解析为 "纬度,经度" 时生效
 * （线上授课无地理语义，ONLINE 档案跳过地理过滤）：按 3× 教师最大服务半径（10km）
 * 或需求侧半径做 geo_distance 预筛，从 sort 取 distanceMeters，Java 侧再按教师
 * radiusM 过滤（radiusM 为空视为不限）。
 * <p>
 * 匹配主链路不允许静默降级：ES 不可用直接抛 INTERNAL_ERROR（「召回服务不可用」）。
 */
@Component
public class EsTeacherRecall {

    static final String INDEX = "teacher_index";
    static final int RECALL_LIMIT = 50;
    /** 默认按教师最大服务半径 10km 的 3 倍做 ES 地理预筛上限。 */
    static final int DEFAULT_GEO_BOUND_M = 30_000;

    /** 召回过滤子句：BASE 恒在，其余可按统计需要剔除。 */
    private enum Clause { GRADE, SUBJECT, BUDGET, MODE, GEO }

    private final ElasticsearchClient client;

    public EsTeacherRecall(@Value("${dianshi.es.hosts:http://localhost:9200}") String hosts) {
        HttpHost[] parsedHosts = Arrays.stream(hosts.split(","))
                .map(String::trim)
                .filter(host -> !host.isEmpty())
                .map(HttpHost::create)
                .toArray(HttpHost[]::new);
        RestClient restClient = RestClient.builder(parsedHosts).build();
        this.client = new ElasticsearchClient(new RestClientTransport(restClient, new JacksonJsonpMapper()));
    }

    /** 召回候选教师列表（已通过半径过滤，含 distanceMeters）。 */
    public List<RecalledTeacher> recall(RecallQuery query) {
        double[] coordinates = parseCoordinates(query.locationHint());
        boolean geoActive = coordinates != null && !query.onlineMode();
        try {
            SearchResponse<Map> response = client.search(search -> search
                            .index(INDEX)
                            .size(RECALL_LIMIT)
                            .query(q -> q.bool(bool -> {
                                applyFilters(bool, query, coordinates, geoActive, EnumSet.noneOf(Clause.class));
                                return bool;
                            }))
                            .sort(sorts(query, geoActive)),
                    Map.class);
            List<RecalledTeacher> candidates = new ArrayList<>();
            for (Hit<Map> hit : response.hits().hits()) {
                Map<String, Object> document = hit.source();
                if (document == null) {
                    continue;
                }
                Double distance = distanceOf(hit, geoActive);
                Integer radius = intValue(document.get("radiusM"));
                // 教师侧半径过滤：radiusM 为空视为不限半径（T078）
                if (distance != null && !GeoRecall.withinRadius(distance, radius)) {
                    continue;
                }
                candidates.add(new RecalledTeacher(String.valueOf(document.get("teacherNo")),
                        distance == null ? null : (int) Math.round(distance)));
            }
            return candidates;
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "召回服务不可用", e);
        }
    }

    /**
     * 召回统计（仅候选不足时调用）：单次 size=0 请求，用 6 个 filter 聚合分别统计
     * 「全条件」与「去掉单一条件」的命中数，相减即各条件的淘汰计数
     * （estimatedNewCandidates 的来源）。放宽 ONLINE 意味着改用线上授课，
     * 因此 noOnline 同时去掉模式过滤与地理过滤（线上教师无基准点，永不过 geo）。
     */
    public RecallStats collectStats(RecallQuery query) {
        double[] coordinates = parseCoordinates(query.locationHint());
        boolean geoActive = coordinates != null && !query.onlineMode();
        try {
            SearchResponse<Void> response = client.search(search -> search
                            .index(INDEX)
                            .size(0)
                            .query(q -> q.matchAll(match -> match))
                            .aggregations("all", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.noneOf(Clause.class)))))
                            .aggregations("noGrade", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.of(Clause.GRADE)))))
                            .aggregations("noSubject", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.of(Clause.SUBJECT)))))
                            .aggregations("noBudget", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.of(Clause.BUDGET)))))
                            .aggregations("noOnline", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.of(Clause.MODE, Clause.GEO)))))
                            .aggregations("noGeo", agg -> agg.filter(filter -> filter.bool(
                                    boolFilters(query, coordinates, geoActive, EnumSet.of(Clause.GEO))))),
                    Void.class);
            long all = docCount(response, "all");
            return new RecallStats(all,
                    docCount(response, "noGrade") - all,
                    docCount(response, "noSubject") - all,
                    docCount(response, "noBudget") - all,
                    docCount(response, "noOnline") - all,
                    docCount(response, "noGeo") - all);
        } catch (IOException | RuntimeException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "召回服务不可用", e);
        }
    }

    // ---------------------------------------------------------------- query building

    /** 返回「构建 BoolQuery」的 builder 函数，可直接用于聚合 filter 子查询的 bool()。 */
    private static java.util.function.Function<BoolQuery.Builder, co.elastic.clients.util.ObjectBuilder<BoolQuery>> boolFilters(
            RecallQuery query, double[] coordinates, boolean geoActive, EnumSet<Clause> skip) {
        return bool -> {
            applyFilters(bool, query, coordinates, geoActive, skip);
            return bool;
        };
    }

    private static void applyFilters(BoolQuery.Builder bool, RecallQuery query,
                                     double[] coordinates, boolean geoActive, EnumSet<Clause> skip) {
        bool.filter(filter -> filter.term(term ->
                term.field("verifyStatus").value(FieldValue.of("APPROVED"))));
        bool.filter(filter -> filter.term(term ->
                term.field("status.keyword").value(FieldValue.of("ACTIVE"))));
        if (!skip.contains(Clause.GRADE)) {
            bool.filter(filter -> filter.term(term ->
                    term.field("gradeBand.keyword").value(FieldValue.of(query.gradeBand()))));
        }
        if (!skip.contains(Clause.SUBJECT)) {
            addSubjectFilter(bool, query);
        }
        if (!skip.contains(Clause.BUDGET)) {
            bool.filter(filter -> filter.range(range -> range
                    .field("pricePerLesson")
                    .gte(JsonData.of(query.budgetMin()))
                    .lte(JsonData.of(query.budgetMax()))));
        }
        if (!skip.contains(Clause.MODE)) {
            if (query.onlineMode()) {
                bool.filter(filter -> filter.term(term ->
                        term.field("onlineEnabled").value(FieldValue.of(true))));
            } else if (query.offlineMode()) {
                bool.filter(filter -> filter.exists(exists -> exists.field("location")));
            }
            // EITHER：不过滤（线上/线下教师皆可）
        }
        if (!skip.contains(Clause.GEO) && geoActive) {
            int bound = query.radiusMeters() != null ? query.radiusMeters() : DEFAULT_GEO_BOUND_M;
            bool.filter(filter -> filter.geoDistance(geo -> geo
                    .field("location")
                    .distance(bound + "m")
                    .location(location -> location.latlon(latlon -> latlon
                            .lat(coordinates[0]).lon(coordinates[1])))));
        }
    }

    /** weakSubjects 对 subjectCodes.keyword 取 should terms（minimum_should_match=1）。 */
    private static void addSubjectFilter(BoolQuery.Builder bool, RecallQuery query) {
        if (query.weakSubjects() == null || query.weakSubjects().isEmpty()) {
            return;
        }
        bool.filter(filter -> filter.bool(subjects -> {
            for (String subject : query.weakSubjects()) {
                if (subject == null || subject.isBlank()) {
                    continue;
                }
                subjects.should(should -> should.terms(terms -> terms
                        .field("subjectCodes.keyword")
                        .terms(values -> values.value(List.of(FieldValue.of(subject.trim()))))));
            }
            subjects.minimumShouldMatch("1");
            return subjects;
        }));
    }

    private static List<SortOptions> sorts(RecallQuery query, boolean geoActive) {
        if (geoActive) {
            return List.of(SortOptions.of(sort -> sort.geoDistance(geo -> geo
                    .field("location")
                    .location(location -> location.latlon(latlon -> latlon
                            .lat(parseCoordinates(query.locationHint())[0])
                            .lon(parseCoordinates(query.locationHint())[1])))
                    .unit(DistanceUnit.Meters)
                    .order(SortOrder.Asc))));
        }
        // 无地理约束：按信用分降序 + teacherNo 升序，保证召回确定性
        return List.of(
                SortOptions.of(sort -> sort.field(field -> field
                        .field("creditScore").order(SortOrder.Desc))),
                SortOptions.of(sort -> sort.field(field -> field
                        .field("teacherNo").order(SortOrder.Asc))));
    }

    // ---------------------------------------------------------------- parsing helpers

    /**
     * 从 sort 取 distanceMeters。elasticsearch-java 8.13 的 geo_distance 排序值
     * 为 {@link FieldValue}（数值或字符串形态）。
     */
    private static Double distanceOf(Hit<Map> hit, boolean geoActive) {
        if (!geoActive || hit.sort() == null || hit.sort().isEmpty()) {
            return null;
        }
        Object raw = hit.sort().get(0);
        String text;
        if (raw instanceof FieldValue value) {
            if (value.isString()) {
                text = value.stringValue();
            } else if (value.isDouble()) {
                text = String.valueOf(value.doubleValue());
            } else if (value.isLong()) {
                text = String.valueOf(value.longValue());
            } else {
                text = String.valueOf(raw);
            }
        } else {
            text = String.valueOf(raw);
        }
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static long docCount(SearchResponse<Void> response, String name) {
        Aggregate aggregate = response.aggregations().get(name);
        if (aggregate == null || !aggregate.isFilter()) {
            return 0;
        }
        return aggregate.filter().docCount();
    }

    /** locationHint 解析为 [lat, lon]；非 "数字,数字"（如 LOC- 引用串）返回 null 跳过地理过滤。 */
    static double[] parseCoordinates(String locationHint) {
        if (locationHint == null || locationHint.isBlank()) {
            return null;
        }
        String[] parts = locationHint.trim().split(",");
        if (parts.length != 2) {
            return null;
        }
        try {
            double lat = Double.parseDouble(parts[0].trim());
            double lon = Double.parseDouble(parts[1].trim());
            if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                return null;
            }
            return new double[]{lat, lon};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
