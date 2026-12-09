package nmk_backend.monitoring;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class MonitoringAsyncConfiguration {
    @Bean
    public RestClient.Builder monitoringRestClientBuilder() {
        return RestClient.builder();
    }

    @Bean(name = "monitoringAlertExecutor")
    public Executor monitoringAlertExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("ops-alert-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        return executor;
    }
}