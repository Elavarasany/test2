package nmk_backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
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
            JsonNode response = restClient.get()
                    .uri(UriComponentsBuilder.fromPath("/search/photos")
                            .queryParam("query", query + " eyewear glasses")
                            .queryParam("per_page", 8)
                            .queryParam("orientation", "squarish")
                            .build()
                            .encode()
                            .toUri())
                    .header("Authorization", "Client-ID " + unsplashAccessKey)
                    .retrieve()
                    .body(JsonNode.class);

            JsonNode results = response == null ? null : response.path("results");
            if (results == null || !results.isArray()) {
                return List.of();
            }

            List<ImageSuggestion> suggestions = new ArrayList<>();
            for (JsonNode photo : results) {
                String imageUrl = photo.path("urls").path("regular").asText("");
                if (imageUrl.isBlank()) {
                    imageUrl = photo.path("urls").path("small").asText("");
                }
                if (imageUrl.isBlank()) continue;

                suggestions.add(new ImageSuggestion(
                        imageUrl,
                        photo.path("alt_description").asText("Eyewear image"),
                        photo.path("user").path("name").asText("Unsplash contributor"),
                        photo.path("links").path("html").asText("")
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

    public record ImageSuggestion(String imageUrl, String alt, String photographer, String sourceUrl) {}
}
