
package nmk_backend.config;

import nmk_backend.entity.Admin;
import nmk_backend.entity.WebsiteImage;
import nmk_backend.repository.AdminRepository;
import nmk_backend.repository.WebsiteImageRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
public class AdminDataInitializer {

    @Value("${admin.bootstrap.username:}")
    private String username;

    @Value("${admin.bootstrap.password:}")
    private String password;

    @Value("${website-images.bootstrap.enabled:true}")
    private boolean websiteImagesBootstrapEnabled;

    @Bean
    public ApplicationRunner createInitialAdmin(
            AdminRepository adminRepository,
            WebsiteImageRepository websiteImageRepository,
            PasswordEncoder passwordEncoder,
            Environment environment
    ) {
        return args -> {

            // Create initial admin
            boolean production = environment.acceptsProfiles(Profiles.of("prod"));
            boolean hasAdmin = adminRepository.count() > 0;
            boolean bootstrapCredentialsProvided = !username.isBlank() && !password.isBlank();

            if (!bootstrapCredentialsProvided) {
                if (production && !hasAdmin) {
                    throw new IllegalStateException(
                            "Production has no administrator account. Configure "
                                    + "ADMIN_BOOTSTRAP_USERNAME and ADMIN_BOOTSTRAP_PASSWORD "
                                    + "before starting the application."
                    );
                }
                System.out.println(
                        hasAdmin
                                ? "Admin bootstrap skipped; an administrator already exists."
                                : "Admin bootstrap skipped. Configure admin environment variables."
                );
            } else if (production && password.length() < 16) {
                throw new IllegalStateException(
                        "Production ADMIN_BOOTSTRAP_PASSWORD must contain at least 16 characters."
                );
            } else if (!adminRepository.existsByUsernameIgnoreCase(username)) {

                Admin admin = new Admin();
                admin.setUsername(username);
                admin.setPassword(passwordEncoder.encode(password));

                adminRepository.save(admin);

                System.out.println("Initial admin account created successfully.");
            }

            // Demo image records are seeded in development/test only. Production must
            // receive client-approved assets through the admin website-image workflow.
            if (!websiteImagesBootstrapEnabled) {
                System.out.println("Website image bootstrap is disabled.");
                return;
            }

            // Insert existing website images only if their keys are missing
            saveImageIfMissing(
                    websiteImageRepository,
                    "LOGO",
                    "Website Logo",
                    "https://placehold.co/300x100?text=NMK+OPTICALS"
            );
            saveImageIfMissing(
                    websiteImageRepository,
                    "HERO",
                    "Homepage Hero",
                    "https://images.unsplash.com/photo-1511499767150-a48a237f0083?w=1200"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_EYEGLASSES",
                    "Eyeglasses",
                    "https://images.unsplash.com/photo-1574258495973-f010dfbb5371?auto=format&fit=crop&w=1200&q=85",
                    "https://images.squarespace-cdn.com/content/v1/61922daa18cacb2b6b0c57d1/0ebb6737-cc72-4b3d-8eaf-2768db7b88cf/Eyewear-product-photography-banner-campaign.jpg",
                    "https://images.unsplash.com/photo-1511499767150-a48a237f0083?w=700"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_SUNGLASSES",
                    "Sunglasses",
                    "https://images.unsplash.com/photo-1508296695146-257a814070b4?auto=format&fit=crop&w=1200&q=85",
                    "https://images.unsplash.com/photo-1659336340455-d759f5ad1bad?w=1200&auto=format&fit=crop&w=900&q=85",
                    "https://images.unsplash.com/photo-1508296695146-257a814070b4?w=700"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_POWER_SUNGLASSES",
                    "Power Sunglasses",
                    "https://www.zeiss.com/content/dam/vis-b2b/reference-master/images/lenses/sunglasses/sunglasses-portfolio/urban-outdoor/sun_benefit_02_01.jpg/_jcr_content/renditions/original.image_file.1707.1280.107%2C0%2C1814%2C1280.file/sun_benefit_02_01.jpg"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_COMPUTER_GLASSES",
                    "Computer Glasses",
                    "https://images.bauerhosting.com/legacy/media/60fe/b0de/bb97/9c89/0c19/b706/blue-light-blocking-glasses.png?ar=16%3A9&auto=format&crop=top&fit=crop&q=80&w=1440",
                    "https://www.welkinsoptic.com/categoryimg/computerglasses.jpg",
                    "https://images.unsplash.com/photo-1517841905240-472988babdf9?w=700"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_CONTACT_LENSES",
                    "Contact Lenses",
                    "https://web.tradekorea.com/product/981/749981/dailyfit%20clear53%20-11.jpg",
                    "https://images.unsplash.com/photo-1574258495973-f010dfbb5371?w=700"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "CATEGORY_ACCESSORIES",
                    "Accessories",
                    "https://dgtopticians.com/cdn/shop/articles/Luxury_Eyewear_Care_Guide.png?v=1749903318&width=1200"
            );

            saveOrUpdateCategoryDefault(
                    websiteImageRepository,
                    "STORE",
                    "Store Interior",
                    "https://images.squarespace-cdn.com/content/v1/5795d7c2b8a79baa23ced763/7afb38d5-1a68-4cd7-bc55-b05d95bd2211/SV7_5416.jpg",
                    "https://vibeoptometry.com/site/assets/files/6560/lobby_2.jpg",
                    "https://images.unsplash.com/photo-1574258495973-f010dfbb5371?w=1000",
                    "https://images.unsplash.com/photo-1441986300917-64674bd600d8?auto=format&fit=crop&w=1600&q=85"
            );

            System.out.println("Website image initialization completed.");
        };
    }

    private void saveOrUpdateCategoryDefault(
            WebsiteImageRepository repository,
            String key,
            String title,
            String url,
            String... previousDefaultUrls
    ) {
        var existing = repository.findByImageKey(key);
        if (existing.isEmpty()) {
            WebsiteImage image = new WebsiteImage();
            image.setImageKey(key);
            image.setTitle(title);
            image.setImageUrl(url);
            repository.save(image);
            System.out.println("Added website image: " + key);
            return;
        }

        WebsiteImage image = existing.get();
        String currentUrl = image.getImageUrl();
        for (String previousDefaultUrl : previousDefaultUrls) {
            if (previousDefaultUrl.equals(currentUrl)) {
                image.setTitle(title);
                image.setImageUrl(url);
                repository.save(image);
                System.out.println("Updated default website image: " + key);
                return;
            }
        }
    }

    private void saveImageIfMissing(
            WebsiteImageRepository repository,
            String key,
            String title,
            String url
    ) {
        if (repository.findByImageKey(key).isEmpty()) {

            WebsiteImage image = new WebsiteImage();
            image.setImageKey(key);
            image.setTitle(title);
            image.setImageUrl(url);

            repository.save(image);

            System.out.println("Added website image: " + key);
        }
    }
}
