package com.zest.mindforgeai.pojo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 管理端创建用户，文档 §十三。
 *
 * @author crx
 * @since 2026-10-08
 */
@Schema(description = "管理端创建用户")
@Data
public class AdminUserCreateDTO {

    @Schema(description = "用户名（2-20 位中英文字符、数字或下划线）", example = "zhangsan")
    @NotBlank(message = "用户名不能为空")
    @Size(min = 2, max = 20, message = "用户名长度需在 2-20 之间")
    @Pattern(regexp = "^[a-zA-Z0-9_\\u4e00-\\u9fa5]{2,20}$", message = "用户名需为 2-20 位中文字符、英文字母、数字或下划线")
    private String username;

    @Schema(description = "邮箱", example = "test@example.com")
    @Pattern(regexp = "^\\s*$|^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,64}$", message = "邮箱格式不正确")
    @Size(max = 64, message = "邮箱最长 64 个字符")
    private String email;

    @Schema(description = "初始密码（6-64 位，不能含空格）")
    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 64, message = "密码长度需在 6-64 之间")
    @Pattern(regexp = "^\\S+$", message = "密码不能包含空格")
    private String password;

    @Schema(description = "昵称；不传则默认与用户名相同")
    @Size(max = 32, message = "昵称最长 32 个字符")
    private String nickname;

    @Schema(description = "角色 id 列表；不传或为空则只绑定默认角色 USER")
    private List<Long> roleIds;
}
