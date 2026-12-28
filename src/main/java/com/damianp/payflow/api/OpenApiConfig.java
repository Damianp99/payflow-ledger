package com.damianp.payflow.api;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI payflowOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Payflow Ledger API")
                        .description("Idempotent double-entry mini ledger with Transactional Outbox and Kafka.")
                        .version("1.0.0")
                        .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")));
    }
}
