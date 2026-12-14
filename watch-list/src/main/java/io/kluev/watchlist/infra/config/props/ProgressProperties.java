package io.kluev.watchlist.infra.config.props;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@Validated
@Data
@AllArgsConstructor
@NoArgsConstructor
@ConfigurationProperties(prefix = "progress.mark-watched")
public class ProgressProperties {
    @NotNull
    public Boolean useNflow = Boolean.FALSE;
}