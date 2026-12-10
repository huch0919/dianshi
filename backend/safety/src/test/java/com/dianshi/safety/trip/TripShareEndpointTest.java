package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.safety.domain.SafetyEvent;
import com.dianshi.safety.domain.SafetyEventRepository;
import com.dianshi.safety.sos.SosService;
import com.dianshi.safety.web.SafetyController;
import com.dianshi.safety.web.TripController;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T065 真 Redis 验收（redis:7-alpine）：
 * <ul>
 *   <li>{@code POST /v1/teacher/safety/trip-share} 写 {@code trip:share:{lessonNo}}，另一实例（registryB）立即可见；</li>
 *   <li>开关联动首访打卡：未开启 → 409「首访未开启行程共享」，开启后可打卡，关闭后再次被拒；</li>
 *   <li>非本人操作 403；家长越权读 403、课次不存在 404、未认证 401。</li>
 * </ul>
 */
@Testcontainers
class TripShareEndpointTest {

    private static final String LESSON_NO = "L001";
    private static final long TEACHER = 10L;
    private static final long GUARDIAN = 20L;
    private static final double LAT = 39.9042;
    private static final double LON = 116.4074;
    private static final Instant START = Instant.now().minusSeconds(3600);
    private static final Instant END = Instant.now().plusSeconds(3600);

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private static RedisTripShareRegistry registryA;
    private static RedisTripShareRegistry registryB;
    private static CheckinService checkinService;
    private static InMemorySafetyEventRepository events;
    private static MockMvc mockMvc;

    @BeforeAll
    static void setUp() {
        RedisStandaloneConfiguration configuration =
                new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();

        // 两个实例共享同一 Redis，用于验证开关跨实例可见
        registryA = new RedisTripShareRegistry(redis);
        registryB = new RedisTripShareRegistry(redis);

        LessonAccessPort accessPort = lessonNo -> LESSON_NO.equals(lessonNo)
                ? Optional.of(new LessonAccessPort.LessonAccess(TEACHER, GUARDIAN, START, END))
                : Optional.empty();
        events = new InMemorySafetyEventRepository();
        TeacherLocationPort locationPort = lessonNo ->
                Optional.of(new TeacherLocationPort.TeacherLocation(LAT, LON, 1000));
        checkinService = new CheckinService(registryA, locationPort, events, accessPort);

        TripShareService shareService = new TripShareService(registryA, accessPort);
        TripPointService pointService =
                new TripPointService(mock(TripPointRepository.class), accessPort, registryA);

        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TripController(shareService, pointService),
                        new SafetyController(checkinService, mock(SosService.class)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper),
                        new StringHttpMessageConverter())
                .build();
    }

    @BeforeEach
    void cleanState() {
        redis.delete(RedisTripShareRegistry.KEY_PREFIX + LESSON_NO);
        events.events.clear();
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    @DisplayName("开启行程共享写入 Redis，另一实例立即可见且带 TTL")
    void shareEndpointEnablesSwitchAcrossInstances() throws Exception {
        AuditContext.set(TEACHER, "TEACHER");

        mockMvc.perform(post("/v1/teacher/safety/trip-share")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lessonNo\":\"L001\",\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tripShared").value(true));

        assertThat(registryA.isEnabled(LESSON_NO)).isTrue();
        assertThat(registryB.isEnabled(LESSON_NO))
                .as("另一实例读同一 Redis 键必须看到开关已开启")
                .isTrue();
        Long ttl = redis.getExpire(RedisTripShareRegistry.KEY_PREFIX + LESSON_NO);
        assertThat(ttl).isNotNull();
        assertThat(ttl).isGreaterThan(0L);
    }

    @Test
    @DisplayName("开关联动首访打卡：未开启 409，开启后可打卡落 safety_event")
    void firstVisitCheckinFollowsTripShareSwitch() throws Exception {
        AuditContext.set(TEACHER, "TEACHER");

        mockMvc.perform(post("/v1/teacher/lessons/L001/checkin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":39.9042,\"longitude\":116.4074,\"firstVisit\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40900))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("行程共享")));
        assertThat(events.events).isEmpty();

        mockMvc.perform(post("/v1/teacher/safety/trip-share")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lessonNo\":\"L001\",\"enabled\":true}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/v1/teacher/lessons/L001/checkin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":39.9042,\"longitude\":116.4074,\"firstVisit\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.withinRadius").value(true));
        assertThat(events.events).hasSize(1);
        assertThat(events.events.get(0).eventType()).isEqualTo(SafetyEvent.EventType.CHECKIN);
        assertThat(events.events.get(0).latitude()).isEqualTo(LAT);
    }

    @Test
    @DisplayName("关闭行程共享后首访打卡重新被拒（409）")
    void disablingShareClosesFirstVisitGate() {
        AuditContext.set(TEACHER, "TEACHER");
        registryA.setEnabled(LESSON_NO, true, null);

        registryA.setEnabled(LESSON_NO, false, null);

        assertThat(registryB.isEnabled(LESSON_NO)).isFalse();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> checkinService.checkin(LESSON_NO, LAT, LON, true))
                .isInstanceOfSatisfying(com.dianshi.common.error.BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(com.dianshi.common.error.ErrorCode.CONFLICT));
        assertThat(events.events).isEmpty();
    }

    @Test
    @DisplayName("非本人课次操作行程共享 → 403")
    void otherTeacherCannotToggle() throws Exception {
        AuditContext.set(999L, "TEACHER");

        mockMvc.perform(post("/v1/teacher/safety/trip-share")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lessonNo\":\"L001\",\"enabled\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40300));
        assertThat(registryA.isEnabled(LESSON_NO)).isFalse();
    }

    @Test
    @DisplayName("家长可读本课次行程；越权 403、课次不存在 404、未认证 401")
    void parentTripAuthorization() throws Exception {
        registryA.setEnabled(LESSON_NO, true, null);

        AuditContext.set(GUARDIAN, "GUARDIAN");
        mockMvc.perform(get("/v1/parent/lessons/L001/trip"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lessonNo").value(LESSON_NO))
                .andExpect(jsonPath("$.data.tripShared").value(true))
                .andExpect(jsonPath("$.data.lastPoint").value(org.hamcrest.Matchers.nullValue()));

        AuditContext.set(999L, "GUARDIAN");
        mockMvc.perform(get("/v1/parent/lessons/L001/trip"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40300));

        AuditContext.set(GUARDIAN, "GUARDIAN");
        mockMvc.perform(get("/v1/parent/lessons/L-NOT-EXIST/trip"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40400));

        AuditContext.clear();
        mockMvc.perform(get("/v1/parent/lessons/L001/trip"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));
    }

    /** 内存安全事件仓储（打卡落库断言用，不引入第二套真库容器）。 */
    private static final class InMemorySafetyEventRepository implements SafetyEventRepository {
        private final List<SafetyEvent> events = new ArrayList<>();

        @Override
        public SafetyEvent save(SafetyEvent event) {
            events.add(event);
            return event;
        }

        @Override
        public Optional<SafetyEvent> findBySosNo(String sosNo) {
            return events.stream().filter(event -> event.sosNo().equals(sosNo)).findFirst();
        }

        @Override
        public Optional<SafetyEvent> findLatestByLesson(String lessonNo, SafetyEvent.EventType eventType) {
            return events.stream()
                    .filter(event -> event.lessonNo().equals(lessonNo) && event.eventType() == eventType)
                    .reduce((first, second) -> second);
        }

        @Override
        public List<SafetyEvent> findAll() {
            return List.copyOf(events);
        }

        @Override
        public int purgeCoordinatesBefore(Instant cutoff) {
            return 0;
        }
    }
}
