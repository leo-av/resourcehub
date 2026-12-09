package app.resourcehub.runtime;

import app.resourcehub.runtime.config.RuntimeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(RuntimeProperties.class)
public class ResourceHubRuntimeApplication {

    public static void main(String[] args) {
        SpringApplication.run(ResourceHubRuntimeApplication.class, args);
    }
}
