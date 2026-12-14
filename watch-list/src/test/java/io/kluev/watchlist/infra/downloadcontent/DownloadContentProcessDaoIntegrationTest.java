package io.kluev.watchlist.infra.downloadcontent;

import io.kluev.watchlist.app.downloadcontent.ContentItemIdentity;
import io.kluev.watchlist.app.downloadcontent.DownloadContentProcess;
import io.kluev.watchlist.infra.googlesheet.clientimpl.GoogleSheetsClient;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.stream.Collectors;

import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.INITIAL;
import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.PAUSED;
import static io.kluev.watchlist.app.downloadcontent.DownloadContentProcessStatus.PROCESSING;
import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("unused")
@MockitoBean(types = GoogleSheetsClient.class)
@Tag("IntegrationTest")
@Testcontainers
@Transactional
@SpringBootTest(properties = "spring.temporal.start-workers=false")
class DownloadContentProcessDaoIntegrationTest {

    @Autowired
    private JdbcOperations jdbcOperations;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DownloadContentProcessDao downloadContentProcessDao;

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgreSQL = new PostgreSQLContainer("postgres:14");

    // nflow.db.* is forwarded from spring.datasource.* via placeholders in application.yaml.
    // @ServiceConnection supplies the container connection through a ConnectionDetails bean only,
    // not through the Environment, so mirror the container settings into spring.datasource.*
    // to keep the placeholders (and thus the nflow pool) pointed at the container.
    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgreSQL::getJdbcUrl);
        registry.add("spring.datasource.username", postgreSQL::getUsername);
        registry.add("spring.datasource.password", postgreSQL::getPassword);
    }


    @Test
    void test_add_new_and_save_process() {
        // given
        var process = DownloadContentProcess
                .builder()
                .contentItemIdentity(new ContentItemIdentity("kinopoisk-123"))
                .torrFilePath("/tmp/some_file.torr")
                .build();

        // when
        downloadContentProcessDao.save(process);

        // then
        var result = jdbcClient.sql("SELECT * FROM download_content_process WHERE content_item_identity = 'kinopoisk-123'")
                .query(DownloadContentTaskDbRecordRowMapper.INSTANCE)
                .optional()
                .orElse(null);

        assertThat(result).isNotNull();
        assertThat(result.id()).isNotNull();
        assertThat(result.runIteration()).isZero();
        assertThat(result.createdAt()).isNotNull();
        assertThat(result.status()).isEqualTo(INITIAL.name());
        assertThat(result.contentItemIdentity()).isEqualTo("kinopoisk-123");
        assertThat(result.torrFilePath()).isEqualTo("/tmp/some_file.torr");
    }

    @Sql("/sql/add_download_processes.sql")
    @Test
    void test_update_process() {
        // given
        var initialRecord = jdbcClient.sql("SELECT * FROM download_content_process WHERE content_item_identity = 'mvi-005'")
                .query(DownloadContentTaskDbRecordRowMapper.INSTANCE)
                .optional()
                .orElse(null);

        assertThat(initialRecord).isNotNull();
        assertThat(initialRecord.id()).isNotNull();
        assertThat(initialRecord.contentPath()).isNull();
        assertThat(initialRecord.torrInfoHash()).isNull();

        // when
        var savedSuccessfully = downloadContentProcessDao.save(DownloadContentProcess
                .builder()
                .id(initialRecord.id())
                .contentItemIdentity(new ContentItemIdentity("mvi-005"))
                .torrFilePath("/file005") // same as in the fixture row; updates operate on fully loaded processes
                .status(PAUSED)
                .contentPath("/home/user/downloads/mvi-005")
                .torrInfoHash("0001100011")
                .build());

        assertThat(savedSuccessfully).isTrue();

        // then
        var updatedRecord = jdbcClient.sql("SELECT * FROM download_content_process WHERE content_item_identity = 'mvi-005'")
                .query(DownloadContentTaskDbRecordRowMapper.INSTANCE)
                .optional()
                .orElse(null);

        assertThat(updatedRecord).isNotNull();
        assertThat(updatedRecord.status()).isEqualTo(PAUSED.name());
        assertThat(updatedRecord.contentPath()).isEqualTo("/home/user/downloads/mvi-005");
        assertThat(updatedRecord.torrInfoHash()).isEqualTo("0001100011");
    }

    @Sql("/sql/add_download_processes.sql")
    @Test
    void test_load_for_processing() {
        // given -> setup Sql
        // when
        var result = downloadContentProcessDao.getActive();

        // then
        assertThat(result).isNotEmpty();

        var statuses = result.stream().map(DownloadContentProcess::getStatus).collect(Collectors.toSet());
        assertThat(statuses).containsOnly(INITIAL, PROCESSING);

        for (DownloadContentProcess downloadContentProcess : result) {
            assertThat(downloadContentProcess.getCreatedAt()).isNotNull();
            assertThat(downloadContentProcess.getNextRunAfter()).isNotNull();
        }
    }

}