package com.ognjen.diplomski;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.ognjen.diplomski.repository.*;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ognjen.diplomski.ai.service.AiCommandService;

// Context smoke test only: never require a live database or initialize production persistence.
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "ai.lifecycle.scheduling.enabled=false",
        "logging.level.root=WARN", "logging.level.org.springframework.web=WARN", "debug=false"
})
@MockitoBean(types = {AppUserRepository.class, RoleRepository.class, CustomerRepository.class,
        ProductRepository.class, RequisitionRepository.class, SalesReportRepository.class,
        GoodsRequestRepository.class, AdvertisingMaterialRepository.class,
        AdvertisingMaterialDistributionRepository.class, JdbcTemplate.class,
        AiCommandService.class})
class DiplomskiApplicationTests {

	@Test
	void contextLoads() {
	}

}
