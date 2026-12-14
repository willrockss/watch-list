package io.kluev.watchlist.infra.config.beans;

import com.google.api.services.sheets.v4.Sheets;
import io.kluev.watchlist.app.DownloadableContentGateway;
import io.kluev.watchlist.app.EnlistWatchedMovieHandler;
import io.kluev.watchlist.app.ExternalMovieDatabase;
import io.kluev.watchlist.app.GetWatchListHandler;
import io.kluev.watchlist.app.LockService;
import io.kluev.watchlist.app.PlayHandler;
import io.kluev.watchlist.app.SeriesRepository;
import io.kluev.watchlist.app.VideoType;
import io.kluev.watchlist.app.chat.ChatGateway;
import io.kluev.watchlist.app.downloadcontent.DownloadProcessCoordinator;
import io.kluev.watchlist.app.downloadcontent.QBitClient;
import io.kluev.watchlist.app.progress.EpisodeWatchedSpecification;
import io.kluev.watchlist.app.progress.NodeRedNotifier;
import io.kluev.watchlist.app.progress.ProgressHandlerV2;
import io.kluev.watchlist.app.progress.VideoItemWatchedSpecification;
import io.kluev.watchlist.app.progress.VideoWatchedSpecification;
import io.kluev.watchlist.app.progress.workflow.MarkWatchedWorkflow;
import io.kluev.watchlist.app.searchcontent.SearchContentHandler;
import io.kluev.watchlist.domain.MovieRepository;
import io.kluev.watchlist.domain.SeriesIdGenerator;
import io.kluev.watchlist.domain.SimpleOffsetWatchDateStrategy;
import io.kluev.watchlist.domain.WatchDateStrategy;
import io.kluev.watchlist.infra.CompositeSeriesRepository;
import io.kluev.watchlist.infra.NodeRedSeriesRepository;
import io.kluev.watchlist.infra.SimpleLockService;
import io.kluev.watchlist.infra.chat.ChatSessionStore;
import io.kluev.watchlist.infra.chat.StubChatGateway;
import io.kluev.watchlist.infra.config.management.PidInfoContributor;
import io.kluev.watchlist.infra.config.props.DownloadProperties;
import io.kluev.watchlist.infra.config.props.GoogleSheetProperties;
import io.kluev.watchlist.infra.config.props.JacRedProperties;
import io.kluev.watchlist.infra.config.props.JackettProperties;
import io.kluev.watchlist.infra.config.props.NodeRedIntegrationProperties;
import io.kluev.watchlist.infra.config.props.ProgressProperties;
import io.kluev.watchlist.infra.config.props.ProwlarrProperties;
import io.kluev.watchlist.infra.config.props.QBitClientProperties;
import io.kluev.watchlist.infra.config.props.SearchContentProperties;
import io.kluev.watchlist.infra.config.props.TelegramBotProperties;
import io.kluev.watchlist.infra.config.props.VideoServerProperties;
import io.kluev.watchlist.infra.config.props.VkontakteBotProperties;
import io.kluev.watchlist.infra.downloadcontent.DownloadContentProcessDao;
import io.kluev.watchlist.infra.googlesheet.GoogleSheetsSeriesRepository;
import io.kluev.watchlist.infra.googlesheet.GoogleSheetsWatchListRepository;
import io.kluev.watchlist.infra.googlesheet.clientimpl.GoogleSheetsClient;
import io.kluev.watchlist.infra.jackett.JackettRestGateway;
import io.kluev.watchlist.infra.jacred.JacRedRestGateway;
import io.kluev.watchlist.infra.kinopoisk.KinopoiskClient;
import io.kluev.watchlist.infra.prowlarr.ProwlarrRestGateway;
import io.kluev.watchlist.infra.qbit.QBitClientImpl;
import io.kluev.watchlist.infra.telegrambot.LazyTelegramBotInitializer;
import io.kluev.watchlist.infra.telegrambot.NoopTelegramSessionStore;
import io.kluev.watchlist.infra.telegrambot.PgTelegramSessionStore;
import io.kluev.watchlist.infra.telegrambot.TelegramChatGateway;
import io.kluev.watchlist.infra.telegrambot.TelegramSessionStore;
import io.kluev.watchlist.infra.telegrambot.WatchListTGBot;
import io.kluev.watchlist.infra.vkbot.VkChatGateway;
import io.kluev.watchlist.infra.vkbot.WatchListVkBot;
import io.micrometer.core.instrument.MeterRegistry;
import io.nflow.engine.service.WorkflowInstanceService;
import io.nflow.engine.workflow.instance.WorkflowInstanceFactory;
import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.micrometer.metrics.autoconfigure.MeterRegistryCustomizer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.retry.backoff.FixedBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.client.RestClient;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.starter.SpringLongPollingBot;
import org.telegram.telegrambots.longpolling.starter.TelegramBotInitializer;
import org.telegram.telegrambots.meta.generics.TelegramClient;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;

@SuppressWarnings("unused")
@Configuration
public class MainBeansConfig {

    @Bean
    public RestClient restClient(RestClient.Builder builder) {
        return builder
                .requestFactory(new HttpComponentsClientHttpRequestFactory())
                .build();
    }


    @Bean
    public RestClient slowEndpointRestClient(
            RestClient.Builder builder,
            @Value("${rest-client.slow-endpoint.timeout:3m}") Duration timeoutValue
    ) {
        var timeout = Timeout.of(timeoutValue);
        var connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(timeout)
                .setSocketTimeout(timeout)
                .build();

        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(connectionConfig)
                .build();

        var requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(timeout)
                .build();

        HttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .build();

        return builder
                .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .build();
    }
    /**
     * This client has small timeout to quickly check remote service availability
     */
    @Bean
    public RestClient restClientChecker(RestClient.Builder builder) {
        var timeout = Timeout.ofSeconds(2);
        var connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(timeout)
                .setSocketTimeout(timeout)
                .build();

        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(connectionConfig)
                .build();

        var requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(timeout)
                .build();

        HttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connectionManager)
                .setDefaultRequestConfig(requestConfig)
                .build();

        return builder
                .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .build();
    }

    @Bean
    public NodeRedSeriesRepository nodeRedSeriesRepository(
            RestClient restClient,
            NodeRedIntegrationProperties properties,
            VideoServerProperties videoServerProperties
    ) {
        return new NodeRedSeriesRepository(seriesIdGenerator(), restClient, properties, videoServerProperties);
    }

    @Bean
    public GoogleSheetsClient googleSheetsClient(
            Sheets service,
            GoogleSheetProperties props
    ) {
        return new GoogleSheetsClient(service, props);
    }

    @Bean
    public GoogleSheetsSeriesRepository googleSheetsSeriesRepository(
            GoogleSheetsClient googleSheetsClient,
            WatchDateStrategy watchDateStrategy
    ) {
        return new GoogleSheetsSeriesRepository(googleSheetsClient, watchDateStrategy);
    }

    @Bean
    public SeriesRepository seriesRepository(
            NodeRedSeriesRepository nodeRedSeriesRepository,
            GoogleSheetsSeriesRepository googleSheetsSeriesRepository
    ) {
        return new CompositeSeriesRepository(nodeRedSeriesRepository, googleSheetsSeriesRepository);
    }

    @Bean
    public GetWatchListHandler getWatchListHandler(
            SeriesRepository seriesRepository,
            MovieRepository movieRepository,
            VideoServerProperties videoServerProperties,
            ExecutorService virtualThreadExecutorService
    ) {
        return new GetWatchListHandler(seriesRepository, movieRepository, videoServerProperties, virtualThreadExecutorService);
    }

    @Bean
    public PlayHandler playHandler(NodeRedIntegrationProperties properties, RestClient restClient) {
        return new PlayHandler(restClient, properties);
    }

    @Bean
    public SeriesIdGenerator seriesIdGenerator() {
        return new SeriesIdGenerator();
    }

    @Bean
    public LockService lockService() {
        return new SimpleLockService();
    }

    @Bean
    public RetryTemplate retryTemplate() {
        var template = new RetryTemplate();
        var backOff = new FixedBackOffPolicy();
        backOff.setBackOffPeriod(200);
        template.setBackOffPolicy(backOff);
        template.setRetryPolicy(new SimpleRetryPolicy(3, Map.of(IOException.class, true)));
        return template;
    }

    @Bean
    public MovieRepository googleSheetsWatchListRepository(
            Sheets sheetsService,
            GoogleSheetProperties properties,
            RetryTemplate retryTemplate
    ) {
        return new GoogleSheetsWatchListRepository(sheetsService, properties, retryTemplate);
    }

    @Bean
    public ExternalMovieDatabase kinopoiskExternalMovieDatabase(@Value("${integration.kinopoisk.api.key}") String apiKey) {
        return new KinopoiskClient(apiKey);
    }


    @ConditionalOnProperty(name = "integration.telegram-bot.session-store-type", havingValue = "PG", matchIfMissing = true)
    @Bean
    public TelegramSessionStore pgTelegramSessionStore(JdbcClient jdbcClient) {
        return new PgTelegramSessionStore(jdbcClient);
    }

    @ConditionalOnProperty(name = "integration.telegram-bot.session-store-type", havingValue = "NOOP")
    @Bean
    public TelegramSessionStore noopTetelegramSessionStore() {
        return new NoopTelegramSessionStore();
    }

    @Bean
    public TelegramClient okHttpTelegramClient(@Value("${integration.telegram-bot.api.key}") String apiKey) {
        return new OkHttpTelegramClient(apiKey);
    }

    @ConditionalOnProperty(value = "integration.telegram-bot.enabled", havingValue = "true", matchIfMissing = true)
    @Bean
    public TelegramBotInitializer lazyTelegramBotInitializer(
            TelegramBotsLongPollingApplication tgApp,
            List<SpringLongPollingBot> longPollingBots
    ) {
        return new LazyTelegramBotInitializer(tgApp, longPollingBots);
    }

    @ConditionalOnProperty(value = "integration.telegram-bot.enabled", havingValue = "true", matchIfMissing = true)
    @Bean
    public WatchListTGBot watchListTGBot(
            @Value("${integration.telegram-bot.api.key}") String apiKey,
            @Value("${integration.telegram-bot.allowed-users}") Set<String> allowedUsers,
            TelegramClient telegramClient,
            TelegramSessionStore telegramSessionStore,
            ApplicationEventPublisher eventPublisher
    ) {
        return new WatchListTGBot(
                apiKey,
                allowedUsers,
                telegramClient,
                telegramSessionStore,
                eventPublisher
        );
    }

    @ConditionalOnProperty(value = "integration.chats.vkontakte.enabled", havingValue = "true")
    @Bean
    public ChatGateway vkChatGateway(
            VkontakteBotProperties props,
            ChatSessionStore chatSessionStore
    ) {
        return new VkChatGateway(props, chatSessionStore);
    }

    @ConditionalOnProperty(value = "integration.chats.vkontakte.enabled", havingValue = "true")
    @Bean
    public WatchListVkBot watchListVkBot(
            @Value("${integration.chats.vkontakte.group-id}") Long groupId,
            @Value("${integration.chats.vkontakte.group-token}") String groupToken,
            ChatSessionStore chatSessionStore,
            ApplicationEventPublisher eventPublisher

    ) {
        return new WatchListVkBot(groupId, groupToken, chatSessionStore, eventPublisher);
    }

    @ConditionalOnMissingBean(ChatGateway.class)
    @Bean
    public ChatGateway stubChatGateway() {
        return new StubChatGateway();
    }

    @Bean
    public EnlistWatchedMovieHandler enlistWatchedMovieHandler(MovieRepository movieRepository) {
        return new EnlistWatchedMovieHandler(movieRepository);
    }

    @ConditionalOnProperty(value = "integration.jackett.enabled", havingValue = "true", matchIfMissing = true)
    @Bean
    public DownloadableContentGateway jackettRestGateway(JackettProperties properties, RestClient slowEndpointRestClient) {
        return new JackettRestGateway(properties, slowEndpointRestClient);
    }

    @ConditionalOnProperty(value = "integration.prowlarr.enabled", havingValue = "true")
    @Bean
    public DownloadableContentGateway prowlarrRestGateway(ProwlarrProperties properties, RestClient slowEndpointRestClient) {
        return new ProwlarrRestGateway(properties, slowEndpointRestClient);
    }

    @ConditionalOnProperty(value = "integration.jacred.enabled", havingValue = "true")
    @Bean
    public DownloadableContentGateway jacRedRestGateway(JacRedProperties properties, RestClient slowEndpointRestClient) {
        return new JacRedRestGateway(properties, slowEndpointRestClient);
    }

    @ConditionalOnProperty(value = "integration.telegram-bot.enabled")
    @Bean
    public ChatGateway telegramChatGateway(
            TelegramClient telegramClient,
            TelegramSessionStore telegramSessionStore,
            TelegramBotProperties telegramBotProperties
    ) {
        return new TelegramChatGateway(telegramClient, telegramSessionStore, telegramBotProperties);
    }

    @Bean
    public SearchContentHandler searchContentHandler(
            SearchContentProperties properties,
            DownloadableContentGateway downloadableContentGateway,
            ChatGateway chatGateway,
            ApplicationEventPublisher eventPublisher
    ) {
        return new SearchContentHandler(properties, downloadableContentGateway, chatGateway, eventPublisher);
    }

    @Bean
    public DownloadContentProcessDao downloadContentProcessDao(JdbcClient jdbcClient) {
        return new DownloadContentProcessDao(jdbcClient);
    }

    @ConditionalOnProperty(value = "toggles.download-coordinator.enabled", matchIfMissing = true)
    @Bean
    public DownloadProcessCoordinator downloadProcessCoordinator(
            DownloadContentProcessDao downloadContentProcessDao,
            QBitClient qBitClient,
            DownloadProperties downloadProperties,
            ApplicationEventPublisher eventPublisher,
            MovieRepository movieRepository,
            TransactionOperations tx
    ) {
        return new DownloadProcessCoordinator(
                downloadContentProcessDao,
                qBitClient,
                downloadProperties,
                eventPublisher,
                movieRepository,
                tx
        );
    }

    @Bean
    public QBitClient qBitClient(RestClient restClient, RestClient restClientChecker, QBitClientProperties properties) {
        return new QBitClientImpl(restClient, properties);
    }

    @Bean
    MeterRegistryCustomizer<MeterRegistry> metricsCommonTags(
            @Value("${spring.application.name}") String appName
    ) {
        return registry -> registry
                .config()
                .commonTags("application", appName);
    }

    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }

    @Bean
    public WatchDateStrategy watchDateStrategy() {
        return new SimpleOffsetWatchDateStrategy(3); // TODO read from config
    }

    @Bean
    public NodeRedNotifier nodeRedNotifier(RestClient restClient, NodeRedIntegrationProperties properties) {
        return new NodeRedNotifier(restClient, properties);
    }

    @Bean
    public MarkWatchedWorkflow markWatchedWorkflow(
            MovieRepository movieRepository,
            WatchDateStrategy watchDateStrategy,
            Clock clock,
            SeriesRepository seriesRepository,
            NodeRedNotifier nodeRedNotifier
    ) {
        return new MarkWatchedWorkflow(movieRepository, watchDateStrategy, clock, seriesRepository, nodeRedNotifier);
    }

    @Bean
    public ProgressHandlerV2 progressHandlerV2(
            MovieRepository movieRepository,
            WatchDateStrategy watchDateStrategy,
            Clock clock,
            ProgressProperties progressProperties,
            WorkflowInstanceService workflowInstanceService,
            WorkflowInstanceFactory workflowInstanceFactory,
            NodeRedNotifier nodeRedNotifier,
            LockService lockService,
            SeriesRepository seriesRepository,
            List<VideoItemWatchedSpecification> specs

    ) {
        var specsMap = specs.stream().collect(Collectors.toMap(VideoItemWatchedSpecification::getVideoType, Function.identity()));
        return new ProgressHandlerV2(movieRepository, watchDateStrategy, clock, progressProperties, workflowInstanceService, workflowInstanceFactory, nodeRedNotifier, lockService, seriesRepository, specsMap);
    }

    @Bean
    public ExecutorService virtualThreadExecutorService() {
        var factory = Thread.ofVirtual().name("virtual-thread-", 0).factory();
        return Executors.newThreadPerTaskExecutor(factory);
    }


    @Bean
    public PidInfoContributor pidInfoContributor() {
        return new PidInfoContributor();
    }

    @Bean
    public VideoItemWatchedSpecification episodeWatchedSpecification(
            @Value("${watch-threshold.episode.percent:98.0}")
            Double episodeThresholdPercent
    ) {
        return new EpisodeWatchedSpecification(episodeThresholdPercent);
    }

    @Bean
    public VideoItemWatchedSpecification movieWatchedSpecification(
            @Value("${watch-threshold.movie.percent:95.0}")
            Double episodeThresholdPercent
    ) {
        return new VideoWatchedSpecification(episodeThresholdPercent);
    }

    @Bean
    public VideoItemWatchedSpecification defaultWatchedSpecification(
            @Value("${watch-threshold.default.percent:99.0}")
            Double episodeThresholdPercent
    ) {
        return new VideoItemWatchedSpecification() {
            @Override
            public VideoType getVideoType() {
                return null;
            }

            @Override
            public boolean isWatched(double progress) {
                return progress > 99.0;
            }
        };
    }
}