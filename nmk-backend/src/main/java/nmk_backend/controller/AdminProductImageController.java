package nmk_backend.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/admin/products/image-suggestions")
public class AdminProductImageController {

    private final RestClient restClient;
    private final String unsplashAccessKey;

    public AdminProductImageController(
            @Value("${unsplash.api.key:}") String unsplashAccessKey
    ) {
        this.restClient = RestClient.builder().baseUrl("https://api.unsplash.com").build();
        this.unsplashAccessKey = unsplashAccessKey == null ? "" : unsplashAccessKey.trim();
    }

    @GetMapping
    public List<ImageSuggestion> search(
            @RequestParam(required = false) String brand,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String shape,
            @RequestParam(required = false) String color,
            @RequestParam(required = false) String gender
    ) {
        if (unsplashAccessKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Image search is not configured. Add UNSPLASH_ACCESS_KEY to the backend environment."
            );
        }

        String query = Stream.of(brand, shape, color, category, gender)
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .collect(Collectors.joining(" "));

        if (query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Add product details before searching for images");
        }

        try {
            Map<?, ?> response = restClient.get()
                    .uri(UriComponentsBuilder.fromPath("/search/photos")
                            .queryParam("query", query + " eyewear glasses")
                            .queryParam("per_page", 8)
                            .queryParam("orientation", "squarish")
                            .build()
                            .encode()
                            .toUri())
                    .header("Authorization", "Client-ID " + unsplashAccessKey)
                    .retrieve()
                    .body(Map.class);

            Object rawResults = response == null ? null : response.get("results");
            if (!(rawResults instanceof List<?> results)) {
                return List.of();
            }

            List<ImageSuggestion> suggestions = new ArrayList<>();
            for (Object item : results) {
                Map<?, ?> photo = asMap(item);
                Map<?, ?> urls = asMap(photo.get("urls"));
                String imageUrl = text(urls, "regular", "");
                if (imageUrl.isBlank()) {
                    imageUrl = text(urls, "small", "");
                }
                if (imageUrl.isBlank()) continue;

                Map<?, ?> user = asMap(photo.get("user"));
                Map<?, ?> links = asMap(photo.get("links"));

                suggestions.add(new ImageSuggestion(
                        imageUrl,
                        text(photo, "alt_description", "Eyewear image"),
                        text(user, "name", "Unsplash contributor"),
                        text(links, "html", "")
                ));
            }
            return suggestions;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to retrieve image suggestions from Unsplash. Check the API key and Unsplash application limits.",
                    exception
            );
        }
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    private static String text(Map<?, ?> map, String key, String fallback) {
        Object value = map.get(key);
        return value instanceof String string && !string.isBlank() ? string : fallback;
    }

    public record ImageSuggestion(String imageUrl, String alt, String photographer, String sourceUrl) {}
}
