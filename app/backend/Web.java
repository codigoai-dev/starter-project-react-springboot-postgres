package app.backend;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class Web implements WebMvcConfigurer {

    /** Puts each API handler under the path its manifest gives it. */
    @Override
    public void configurePathMatch(PathMatchConfigurer paths) {
        for (Manifests.Module module : Manifests.active()) {
            for (Map<String, Object> api : module.list("api")) {
                String type = module.javaPackage() + ".backend.api." + api.get("handler");
                paths.addPathPrefix(((String) api.get("path")).replaceAll("\\[(\\w+)\\]", "{$1}"),
                        handler -> handler.getName().equals(type));
            }
        }
    }

    /** Refuses changes sent from another website. */
    @Bean
    OncePerRequestFilter sameOrigin() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String origin = request.getHeader("origin");
                boolean safe = java.util.List.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
                if (!safe && origin != null && request.getRequestURI().startsWith("/api/")
                        && !java.util.Objects.equals(authority(origin), request.getHeader("host"))) {
                    response.sendError(403);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    private static String authority(String origin) {
        try {
            return URI.create(origin).getAuthority();
        } catch (IllegalArgumentException error) {
            return null;
        }
    }
}
