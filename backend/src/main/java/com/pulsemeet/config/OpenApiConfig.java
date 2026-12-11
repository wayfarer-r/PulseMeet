package com.pulsemeet.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Knife4j / OpenAPI 3 文档配置
 */
@Configuration
public class OpenApiConfig {

    private static final String TOKEN_SCHEME = "SaToken";

    @Bean
    public OpenAPI pulseMeetOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("PulseMeet AI - 智能会议与 AI 纪要管理系统 API")
                        .description("面向对象课程综合实训项目接口文档（包含账号会员、会议室 FFmpeg 录制、Whisper 异步转录与全文检索）")
                        .version("v1.0.0")
                        .contact(new Contact().name("PulseMeet 研发小组")))
                .addSecurityItem(new SecurityRequirement().addList(TOKEN_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(TOKEN_SCHEME,
                                new SecurityScheme()
                                        .name("token")
                                        .type(SecurityScheme.Type.APIKEY)
                                        .in(SecurityScheme.In.HEADER)
                                        .description("登录后获取的 Sa-Token 凭证")));
    }
}
