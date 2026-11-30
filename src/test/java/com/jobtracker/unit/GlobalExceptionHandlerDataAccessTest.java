package com.jobtracker.unit;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jobtracker.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;

import java.sql.SQLException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerDataAccessTest {

    private static final String SECRET = "pQECAyYgASFYIEg9cywtln1iKxnNwIyaufPzP182hCrz";

    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    @Test
    void dataAccessErrors_doNotLeakColumnValuesToLogsOrResponse() {
        SQLException driverError = new SQLException("Bad value for type long : " + SECRET, "22003");
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "Could not extract column [4] [Bad value for type long : " + SECRET + "]", driverError);

        ResponseEntity<Map<String, Object>> response = new GlobalExceptionHandler().handleDataAccess(ex);

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).doesNotContainValue(SECRET);
        assertThat(String.valueOf(response.getBody())).doesNotContain(SECRET);
        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getFormattedMessage())
                    .contains("event=DATA_ACCESS_ERROR", "sqlState=22003", "java.sql.SQLException")
                    .doesNotContain(SECRET);
            assertThat(event.getThrowableProxy()).isNull();
        });
    }
}
