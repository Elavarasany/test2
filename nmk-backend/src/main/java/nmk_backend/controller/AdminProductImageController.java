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
import java.util.stream.StreamSupport;

@RestController
@RequestMapping("/api/admin/products/image-suggestions")
public class AdminProductImageController {

    private final RestClient restClient;
    private final String pexelsApiKey;

    public AdminProductImageController(
            RestClient.Builder restClientBuilder,
            @Value("${pexels.api.key:}") String pexelsApiKey
    ) {
        this.restClient = restClientBuilder.baseUrl("https://api.pexels.com").build();
        this.pexelsApiKey = pexelsApiKey == null ? "" : pexelsApiKey.trim();
    }

    @GetMapping
    public List<ImageSuggestion> search(
            @RequestParam(required = false) String brand,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String shape,
            @RequestParam(required = false) String color,
            @RequestParam(required = false) String gender
    ) {
        if (pexelsApiKey.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Image search is not configured. Add PEXELS_API_KEY to the backend environment."
            );
        }

        String query = StreamSupport.stream(
                        List.of(brand, shape, color, category, gender).spliterator(), false
                )
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .collect(Collectors.joining(" "));

        if (query.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Add product details before searching for images");
        }

        try {
            JsonNode response = restClient.get()
                    .uri(UriComponentsBuilder.fromPath("/v1/search")
                            .queryParam("query", query + " eyewear product")
                            .queryParam("per_page", 8)
                            .queryParam("orientation", "square")
                            .build()
                            .encode()
                            .toUri())
                    .header("Authorization", pexelsApiKey)
                    .retrieve()
                    .body(JsonNode.class);

            JsonNode photos = response == null ? null : response.path("photos");
            if (photos == null || !photos.isArray()) {
                return List.of();
            }

            List<ImageSuggestion> suggestions = new ArrayList<>();
            for (JsonNode photo : photos) {
                String imageUrl = photo.path("src").path("large").asText("");
                if (imageUrl.isBlank()) {
                    imageUrl = photo.path("src").path("medium").asText("");
                }
                if (imageUrl.isBlank()) continue;

                suggestions.add(new ImageSuggestion(
                        imageUrl,
                        photo.path("alt").asText("Eyewear image"),
                        photo.path("photographer").asText("Pexels contributor"),
                        photo.path("url").asText("")
                ));
            }
            return suggestions;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to retrieve image suggestions right now",
                    exception
            );
        }
    }

    public record ImageSuggestion(String imageUrl, String alt, String photographer, String sourceUrl) {}
}
