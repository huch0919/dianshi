package com.dianshi.booking.web;

/**
 * 完课提交请求（契约 POST /v1/teacher/lessons/{lessonNo}/finish）：summary 可选、最长 500 字。
 * 小结仅作提交留痕（课次表无对应列，评价/仲裁域另行沉淀），服务端只校验长度。
 */
public record LessonFinishCommand(String summary) {
}
