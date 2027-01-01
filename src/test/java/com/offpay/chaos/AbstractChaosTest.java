package com.offpay.chaos;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;

/** No @Transactional here: worker threads must see committed data. */
@SpringBootTest
@ActiveProfiles("test")
@Import(OffPayFixture.class)
abstract class AbstractChaosTest {

    // Singleton container: it must outlive Spring's cached contexts.
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    OffPayFixture fx;
}
