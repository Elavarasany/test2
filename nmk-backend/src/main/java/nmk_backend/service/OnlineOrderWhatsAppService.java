package nmk_backend.service;
import nmk_backend.entity.Order;
import com.fasterxml.jackson.databind.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.text.NumberFormat;
@Service
public class OnlineOrderWhatsAppService {
 private static final Logger log=LoggerFactory.getLogger(OnlineOrderWhatsAppService.class);
 private final JdbcTemplate jdbc; private final ObjectMapper mapper; private final HttpClient http=HttpClient.newHttpClient();
 @Value("${app.whatsapp.enabled:false}") private boolean enabled;
 @Value("${app.whatsapp.api-version:v25.0}") private String apiVersion;
 @Value("${app.whatsapp.phone-number-id:}") private String phoneNumberId;
 @Value("${app.whatsapp.access-token:}") private String accessToken;
 @Value("${app.whatsapp.order-confirmation-template:nmk_order_confirmation}") private String confirmationTemplate;
 @Value("${app.whatsapp.order-dispatched-template:nmk_order_dispatched}") private String dispatchedTemplate;
 @Value("${app.whatsapp.order-template-language:en}") private String language;
 @Value("${app.whatsapp.default-country-code:91}") private String countryCode;
 public OnlineOrderWhatsAppService(JdbcTemplate jdbc,ObjectMapper mapper){this.jdbc=jdbc;this.mapper=mapper;}
 @Transactional public void enqueueOrderConfirmation(Order o){
  String phone=phone(o.getPhone()),key="ORDER_CONFIRMATION:"+o.getId();
  if(!o.isWhatsappOptIn()) phone=null;
  insert(o.getId(),"ORDER_CONFIRMATION",key,phone==null?"":phone,confirmationTemplate,orderReference(o.getId()),formatOrderAmount(o.getTotalAmount()),formatPaymentStatus(o.getPaymentStatus()));
  if(phone==null)jdbc.update("UPDATE online_order_whatsapp_outbox SET status='SKIPPED',last_error='Customer has not opted in to WhatsApp updates or has no valid mobile number' WHERE event_key=?",key);
 }
 @Transactional public Map<String,Object> enqueueDispatch(Long id,String rawUrl){
  String url=validateTrackingUrlForController(rawUrl);
  Map<String,Object> customer=jdbc.query("SELECT phone,whatsapp_opt_in FROM customer_orders WHERE id=?",rs->{if(!rs.next())return null;Map<String,Object> m=new HashMap<>();m.put("phone",rs.getString(1));m.put("optIn",rs.getBoolean(2));return m;},id);
  if(customer==null)throw new IllegalArgumentException("Order not found.");
  String phone=Boolean.TRUE.equals(customer.get("optIn"))?phone((String)customer.get("phone")):null;
  String key="ORDER_DISPATCH:"+id+":"+hash(url);
  insert(id,"ORDER_DISPATCHED",key,phone==null?"":phone,dispatchedTemplate,String.valueOf(id),url,null);
  if(phone==null)jdbc.update("UPDATE online_order_whatsapp_outbox SET status='SKIPPED',last_error='Customer has not opted in to WhatsApp updates or has no valid mobile number' WHERE event_key=?",key);
  return status(id);
 }
 @Transactional(readOnly=true) public Map<String,Object> status(Long id){
  List<Map<String,Object>> rows=jdbc.query("SELECT event_type,status,attempts,provider_message_id,last_error,sent_at,delivered_at,template_name FROM online_order_whatsapp_outbox WHERE order_id=? ORDER BY id",
   (rs,n)->{Map<String,Object> m=new LinkedHashMap<>();m.put("eventType",rs.getString(1));m.put("status",rs.getString(2));m.put("attempts",rs.getInt(3));m.put("providerMessageId",rs.getString(4));m.put("lastError",rs.getString(5));m.put("sentAt",rs.getTimestamp(6));m.put("deliveredAt",rs.getTimestamp(7));m.put("templateName",rs.getString(8));return m;},id);
  return Map.of("orderId",id,"notifications",rows);
 }
 private void insert(Long id,String type,String key,String phone,String template,String p1,String p2,String p3){
  jdbc.update("INSERT INTO online_order_whatsapp_outbox(order_id,event_type,event_key,recipient_phone,template_name,template_language,parameter_1,parameter_2,parameter_3,status,attempts,next_attempt_at,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,'PENDING',0,NOW(),NOW(),NOW()) ON DUPLICATE KEY UPDATE event_key=event_key",id,type,key,phone,template,language,p1,p2,p3);
 }
 @Scheduled(fixedDelayString="${app.whatsapp.retry-delay-ms:60000}") public void dispatchDue(){
  if(!enabled||blank(phoneNumberId)||blank(accessToken))return;
  List<Long> ids=jdbc.query("SELECT id FROM online_order_whatsapp_outbox WHERE status IN ('PENDING','FAILED') AND attempts<5 AND next_attempt_at<=NOW() ORDER BY id LIMIT 20",(rs,n)->rs.getLong(1));
  for(Long id:ids)if(jdbc.update("UPDATE online_order_whatsapp_outbox SET status='SENDING',attempts=attempts+1,updated_at=NOW() WHERE id=? AND status IN ('PENDING','FAILED') AND attempts<5 AND next_attempt_at<=NOW()",id)==1)sendOne(id);
 }
 private void sendOne(Long id){try{
  Map<String,String> d=jdbc.query("SELECT recipient_phone,template_name,template_language,parameter_1,parameter_2,parameter_3 FROM online_order_whatsapp_outbox WHERE id=?",rs->{if(!rs.next())throw new IllegalStateException("Outbox record missing");Map<String,String> m=new HashMap<>();for(int i=1;i<=6;i++)m.put("v"+i,rs.getString(i));return m;},id);
  List<Map<String,Object>> ps=new ArrayList<>();for(int i=4;i<=6;i++)if(d.get("v"+i)!=null)ps.add(Map.of("type","text","text",d.get("v"+i)));
  Map<String,Object> t=Map.of("name",d.get("v2"),"language",Map.of("code",d.get("v3")),"components",List.of(Map.of("type","body","parameters",ps)));
  Map<String,Object> msg=Map.of("messaging_product","whatsapp","to",d.get("v1"),"type","template","template",t);
  HttpRequest req=HttpRequest.newBuilder(URI.create("https://graph.facebook.com/"+apiVersion+"/"+phoneNumberId+"/messages")).header("Authorization","Bearer "+accessToken).header("Content-Type","application/json").timeout(java.time.Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(msg))).build();
  HttpResponse<String> res=http.send(req,HttpResponse.BodyHandlers.ofString());JsonNode json=mapper.readTree(res.body());
  if(res.statusCode()<200||res.statusCode()>=300)throw new IllegalStateException(json.path("error").path("message").asText("Meta API failed"));
  String wamid=json.path("messages").path(0).path("id").asText("");if(wamid.isBlank())throw new IllegalStateException("Meta response did not include message ID");
  jdbc.update("UPDATE online_order_whatsapp_outbox SET status='SENT',provider_message_id=?,sent_at=NOW(),last_error=NULL,updated_at=NOW() WHERE id=?",wamid,id);
 }catch(Exception e){String m=e.getMessage()==null?"WhatsApp send failed":e.getMessage();if(m.length()>900)m=m.substring(0,900);jdbc.update("UPDATE online_order_whatsapp_outbox SET status='FAILED',last_error=?,next_attempt_at=DATE_ADD(NOW(),INTERVAL LEAST(POW(2,attempts),60) MINUTE),updated_at=NOW() WHERE id=?",m,id);log.warn("Online order WhatsApp failed; outboxId={}, exceptionType={}",id,e.getClass().getSimpleName());}}
 private static String orderReference(Long id){return String.format(Locale.ROOT,"NMK-ORD-%05d",id);}
 private static String formatOrderAmount(java.math.BigDecimal amount){
  if(amount==null)return "Amount unavailable";
  NumberFormat format=NumberFormat.getCurrencyInstance(new Locale("en","IN"));
  format.setMinimumFractionDigits(2);format.setMaximumFractionDigits(2);
  return format.format(amount);
 }
 private static String formatPaymentStatus(String status){
  if(status==null||status.isBlank())return "Unknown";
  String normalized=status.trim().toUpperCase(Locale.ROOT);
  if("PAID".equals(normalized))return "Paid";
  if("FAILED".equals(normalized))return "Failed";
  if("PENDING".equals(normalized))return "Pending";
  return normalized.substring(0,1)+normalized.substring(1).toLowerCase(Locale.ROOT);
 }
 private String phone(String raw){if(raw==null)return null;String d=raw.replaceAll("[^0-9]","");if(d.length()==10)d=countryCode+d;return d.length()>=11&&d.length()<=15?d:null;}
 public static String validateTrackingUrlForController(String raw){try{if(raw==null||raw.length()>2048)throw new IllegalArgumentException();URI u=URI.create(raw.trim());if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null||u.getFragment()!=null)throw new IllegalArgumentException();String normalized=u.toASCIIString();if(normalized.length()>2048)throw new IllegalArgumentException();return normalized;}catch(RuntimeException e){throw new IllegalArgumentException("Tracking URL must be a valid HTTPS URL without credentials or fragments.");}}
 private static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
 private static boolean blank(String s){return s==null||s.isBlank();}
}