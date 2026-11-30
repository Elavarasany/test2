package nmk_backend.controller;
import nmk_backend.service.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController @RequestMapping("/api/admin/procurement/direct-receipts")
public class DirectGoodsReceiptController {
 private final DirectGoodsReceiptService service;private final AdminActionAuthorizationService authz;private final AdminLocationAccessService access;
 public DirectGoodsReceiptController(DirectGoodsReceiptService s,AdminActionAuthorizationService a,AdminLocationAccessService l){service=s;authz=a;access=l;}
 @PostMapping public ResponseEntity<?> create(@RequestBody Map<String,Object> body,Authentication auth){
  try{long loc=Long.parseLong(String.valueOf(body.get("locationId")));access.assertCanAccess(auth.getName(),role(auth),loc);return ResponseEntity.status(HttpStatus.CREATED).body(service.create(body,auth.getName()));}
  catch(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",msg(e)));}}
 @GetMapping public ResponseEntity<?> list(@RequestParam Long locationId,Authentication auth){
  try{access.assertCanAccess(auth.getName(),role(auth),locationId);return ResponseEntity.ok(service.list(locationId));}
  catch(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",msg(e)));}}
 @GetMapping("/report")
 public ResponseEntity<?> report(@RequestParam Long locationId,@RequestParam java.time.LocalDate from,
   @RequestParam java.time.LocalDate to,Authentication auth){
  try{
   locations.assertCanAccess(auth.getName(),role(auth),locationId);
   return ResponseEntity.ok(service.report(locationId,from,to));
  }catch(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",msg(e)));}
 }
 @GetMapping("/{id}") public ResponseEntity<?> detail(@PathVariable Long id,Authentication auth){
  try{var d=service.detail(id);access.assertCanAccess(auth.getName(),role(auth),((Number)d.get("locationId")).longValue());return ResponseEntity.ok(d);}
  catch(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("message",msg(e)));}}
 @PostMapping("/{id}/cancel") public ResponseEntity<?> cancel(@PathVariable Long id,
   @RequestHeader(value="X-Admin-Action-Authorization",required=false) String token,Authentication auth){
  try{
   Map<String,Object> draft=service.detail(id);
   locations.assertCanAccess(auth.getName(),role(auth),((Number)draft.get("locationId")).longValue());
   authz.consumeAuthorization(auth.getName(),token,"GOODS_RECEIPT");
   return ResponseEntity.ok(service.cancel(id,auth.getName()));
  }catch(IllegalArgumentException e){return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message",msg(e)));}
 }
 @PostMapping("/{id}/confirm") public ResponseEntity<?> confirm(@PathVariable Long id,@RequestHeader(value="X-Admin-Action-Authorization",required=false) String token,Authentication auth){
  try{var d=service.detail(id);access.assertCanAccess(auth.getName(),role(auth),((Number)d.get("locationId")).longValue());authz.consumeAuthorization(auth.getName(),token,"GOODS_RECEIPT");return ResponseEntity.ok(service.confirm(id,auth.getName()));}
  catch(IllegalArgumentException e){return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message",msg(e)));}}
 private String role(Authentication a){return a.getAuthorities().stream().map(x->x.getAuthority()).filter(x->x.startsWith("ROLE_")).map(x->x.substring(5)).findFirst().orElse("CASHIER");}
 private String msg(Exception e){return e.getMessage()==null?"Invalid goods receipt":e.getMessage();}
}