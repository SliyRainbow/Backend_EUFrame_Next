package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.identity.application.command.UpdateProfileCommand;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.eypasoft.euframe.common.exception.BusinessException;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
public class UserUpdateDTO {
    @Pattern(regexp = "^$|^[A-Za-z0-9_\\-]{3,30}$", message = "用户名仅支持字母、数字、下划线、短横线，长度 3-30 位")
    private String username;

    @Size(max = 30, message = "昵称最长 30 位")
    private String nickname;

    @Size(max = 500, message = "头像 URL 过长")
    private String avatar;

    @Size(max = 255, message = "横幅 URL 过长")
    private String banner;

    @Size(max = 500, message = "个人简介最长 500 字")
    private String bio;

    @Size(max = 30, message = "QQ 号过长")
    @Pattern(regexp = "^$|^\\d{5,15}$", message = "QQ 号格式不正确")
    private String qqId;

    private LocalDate birthday;

    @Pattern(regexp = "^$|^(MALE|FEMALE|OTHER|UNKNOWN)$", message = "性别取值非法")
    private String gender;

    @Size(max = 30, message = "种族字段过长")
    private String race;

    @Pattern(regexp = "^$|^(PUBLIC|FRIENDS|PRIVATE)$", message = "隐私级别非法")
    private String privacy;

    @Size(max = 100, message = "位置字段过长")
    private String location;

    @JsonAnySetter
    public void rejectUnknown(String key, Object value) {
        throw new BusinessException(400, "profile.unsupported_field", "此字段不能通过个人资料接口修改");
    }

    public UpdateProfileCommand toCommand() {
        return new UpdateProfileCommand(
                username, nickname, avatar, banner, bio, qqId,
                birthday, gender, race, privacy, location, null, null
        );
    }
}
