package com.securepay;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** The concurrency cases on H2, the database used for local development. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@Import(TestClockConfig.class)
class MoneySafetyTest extends MoneySafetyCases {
}
