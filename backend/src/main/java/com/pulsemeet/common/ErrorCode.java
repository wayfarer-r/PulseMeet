package com.pulsemeet.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 系统统一错误码枚举
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    SUCCESS(200, "操作成功"),
    PARAM_ERROR(400, "请求参数校验失败"),
    UNAUTHORIZED(401, "未登录或登录态已过期，请重新登录"),
    FORBIDDEN(403, "无权限访问该资源"),
    NOT_FOUND(404, "请求的资源不存在"),
    PAYLOAD_TOO_LARGE(413, "上传文件超过最大限制（500MB）"),

    USERNAME_EXISTS(1001, "该账号已被注册，请更换其他账号"),
    INVALID_CREDENTIALS(1002, "账号或密码错误"),
    USER_NOT_FOUND(1003, "用户不存在"),
    PLAN_NOT_FOUND(1004, "无效的会员套餐编码"),

    MEETING_NOT_FOUND(2001, "会议记录不存在"),
    MEETING_DURATION_EXCEEDED(2002, "超出当前用户等级允许的最大会议时长"),
    MEDIA_FILE_MISSING(2003, "未找到对应的会议音视频文件"),
    MEDIA_PROCESS_ERROR(2004, "音视频转码处理失败"),

    MINUTES_NOT_FOUND(3001, "会议纪要不存在"),
    TRANSCRIBE_IN_PROGRESS(3002, "当前会议正在转录中，请勿重复提交"),
    TRANSCRIBE_ERROR(3003, "Whisper 语音转录失败"),

    MEETING_ROOM_NOT_FOUND(4001, "会议号不存在或参会链接无效"),
    MEETING_ROOM_ENDED(4002, "该场会议已结束"),
    MEETING_ROOM_EXPIRED(4003, "该场会议已超过有效时长"),
    MEETING_ROOM_PASSWORD_WRONG(4004, "入会密码错误"),
    MEETING_ROOM_CONTROL_ERROR(4005, "实时会控操作执行失败"),

    SYSTEM_ERROR(500, "系统内部繁忙，请稍后重试");

    private final int code;
    private final String message;
}
