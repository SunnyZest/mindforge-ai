package com.zest.mindforgeai.pojo.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("DTO 参数校验测试")
class DtoValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    @DisplayName("RegisterDTO: 用户名支持中文、字母、数字、下划线（2-20位）")
    void testRegisterDTOUsername() {
        // 合法中文用户名
        RegisterDTO dtoChinese = new RegisterDTO();
        dtoChinese.setUsername("张三");
        dtoChinese.setEmail("zhangsan@example.com");
        dtoChinese.setCode("123456");
        dtoChinese.setPassword("pass123456");
        assertThat(validator.validate(dtoChinese)).isEmpty();

        // 合法英文字母/数字/下划线用户名
        RegisterDTO dtoAlpha = new RegisterDTO();
        dtoAlpha.setUsername("dev_user_01");
        dtoAlpha.setEmail("dev@test.org");
        dtoAlpha.setCode("654321");
        dtoAlpha.setPassword("securePassword");
        assertThat(validator.validate(dtoAlpha)).isEmpty();

        // 非法用户名：1个字符（过短）
        RegisterDTO dtoShort = new RegisterDTO();
        dtoShort.setUsername("a");
        dtoShort.setEmail("a@example.com");
        dtoShort.setCode("123456");
        dtoShort.setPassword("123456");
        Set<ConstraintViolation<RegisterDTO>> violations = validator.validate(dtoShort);
        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("username"));

        // 非法用户名：含特殊符号
        RegisterDTO dtoSpecial = new RegisterDTO();
        dtoSpecial.setUsername("zhang<san>");
        dtoSpecial.setEmail("zhang@example.com");
        dtoSpecial.setCode("123456");
        dtoSpecial.setPassword("123456");
        violations = validator.validate(dtoSpecial);
        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("username"));
    }

    @Test
    @DisplayName("RegisterDTO: 邮箱校验严格格式")
    void testRegisterDTOEmail() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("testuser");
        dto.setCode("123456");
        dto.setPassword("123456");

        // 缺少顶级域
        dto.setEmail("user@localhost");
        assertThat(validator.validate(dto)).anyMatch(v -> v.getPropertyPath().toString().equals("email"));

        // 缺少@
        dto.setEmail("plainstring");
        assertThat(validator.validate(dto)).anyMatch(v -> v.getPropertyPath().toString().equals("email"));

        // 正常标准邮箱
        dto.setEmail("valid.user@company.com.cn");
        assertThat(validator.validate(dto)).isEmpty();
    }

    @Test
    @DisplayName("RegisterDTO: 密码不能含空格且长度需大于等于6")
    void testRegisterDTOPassword() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("testuser");
        dto.setEmail("test@example.com");
        dto.setCode("123456");

        // 包含空格
        dto.setPassword("123 456");
        assertThat(validator.validate(dto)).anyMatch(v -> v.getPropertyPath().toString().equals("password"));

        // 过短
        dto.setPassword("12345");
        assertThat(validator.validate(dto)).anyMatch(v -> v.getPropertyPath().toString().equals("password"));
    }

    @Test
    @DisplayName("UserUpdateDTO: 允许空白字符串（用于归一化为 null 清空字段）")
    void testUserUpdateDTOBlankPhoneAndEmail() {
        UserUpdateDTO dto = new UserUpdateDTO();
        dto.setPhone("   ");
        dto.setEmail("   ");
        assertThat(validator.validate(dto)).isEmpty();

        dto.setPhone("13800000001");
        dto.setEmail("valid@example.com");
        assertThat(validator.validate(dto)).isEmpty();

        dto.setPhone("12345");
        assertThat(validator.validate(dto)).anyMatch(v -> v.getPropertyPath().toString().equals("phone"));
    }
}
