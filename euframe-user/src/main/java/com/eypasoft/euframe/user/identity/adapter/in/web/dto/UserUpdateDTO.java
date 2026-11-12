package com.eypasoft.euframe.user.identity.adapter.in.web.dto;

import com.eypasoft.euframe.user.identity.application.command.UpdateProfileCommand;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
public class UserUpdateDTO {
    @Size(max = 30, message = "昵称最长 30 位")
    private String nickname;

    @Size(max = 500, message = "头像 URL 过长")
    private String avatar;

    @Size(max = 500, message = "横幅 URL 过长")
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

    // 修改密码相关
    @Size(min = 8, max = 64, message = "原密码长度不合法")
    private String oldPassword;

    @Size(min = 8, max = 64, message = "新密码长度需在 8-64 位之间")
    private String newPassword;

    public UpdateProfileCommand toCommand() {
        return new UpdateProfileCommand(nickname, avatar, banner, bio, qqId, birthday, gender, race, privacy, location, oldPassword, newPassword);
    }
}
