package nmk_backend.service;

import nmk_backend.entity.Admin;
import nmk_backend.repository.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.time.LocalDate;

@Service
public class DirectGoodsReceiptService {
 private final JdbcTemplate db; private final SupplierRepository suppliers; private final InventoryLocationRepository locations;
 private final ProductVariantRepository variants; private final AdminRepository admins; private final InventoryService inventory;
 public DirectGoodsReceiptService(JdbcTemplate db,SupplierRepository suppliers,InventoryLocationRepository locations,
   ProductVariantRepository variants,AdminRepository admins,InventoryService inventory){
  this.db=db;this.suppliers=suppliers;this.locations=locations;this.variants=variants;this.admins=admins;this.inventory=inventory;
 }
 @Transactional public Map<String,Object> create(Map<String,Object> r,String username){
  long supplier=id(r,"supplierId"),location=id(r,"locationId");String reason=txt(r,"reason",500),key=txt(r,"idempotencyKey",100);
  var selectedLocation=locations.findById(location).orElseThrow(()->new IllegalArgumentException("Location not found"));
  if(!selectedLocation.isActive())throw new IllegalArgumentException("Select an active inventory location");
  Admin actor=admin(username);Object raw=r.get("items");if(!(raw instanceof List<?> items)||items.isEmpty())throw new IllegalArgumentException("At least one receipt item is required");
  BigDecimal cgst=money(r,"cgst"),sgst=money(r,"sgst"),igst=money(r,"igst"),discount=money(r,"discount"),charges=money(r,"charges");
  if(igst.signum()>0&&(cgst.signum()>0||sgst.signum()>0))throw new IllegalArgumentException("Use either IGST or CGST + SGST, not both");
  if((cgst.signum()>0)!=(sgst.signum()>0))throw new IllegalArgumentException("Enter both CGST and SGST, or use IGST");
  String fingerprint=receiptFingerprint(supplier,location,reason,items,cgst,sgst,igst,discount,charges);
  var prior=db.queryForList("SELECT id,request_fingerprint AS requestFingerprint,created_by_username AS createdByUsername FROM direct_goods_receipts WHERE idempotency_key=?",key);
  if(!prior.isEmpty())return replayReceipt(prior.get(0),fingerprint,actor.getUsername());
  var registeredSupplier=suppliers.findByIdForUpdate(supplier).orElseThrow(()->new IllegalArgumentException("Supplier not found"));
  if(!registeredSupplier.isActive())throw new IllegalArgumentException("Select an active registered supplier");
  prior=db.queryForList("SELECT id,request_fingerprint AS requestFingerprint,created_by_username AS createdByUsername FROM direct_goods_receipts WHERE idempotency_key=?",key);
  if(!prior.isEmpty())return replayReceipt(prior.get(0),fingerprint,actor.getUsername());
  String no="GRN-"+UUID.randomUUID().toString().substring(0,12).toUpperCase(Locale.ROOT);
  db.update("INSERT INTO direct_goods_receipts(receipt_number,supplier_id,location_id,status,reason,idempotency_key,request_fingerprint,created_by_username,cgst,sgst,igst,discount,charges) VALUES(?,?,?,'DRAFT',?,?,?,?,?,?,?,?,?)",no,supplier,location,reason,key,fingerprint,actor.getUsername(),cgst,sgst,igst,discount,charges);
  long receipt=db.queryForObject("SELECT id FROM direct_goods_receipts WHERE idempotency_key=?",Long.class,key);
  Set<Long> seenVariants = new HashSet<>();
  for(Object rawItem:items){
   if(!(rawItem instanceof Map<?,?> m))throw new IllegalArgumentException("Invalid receipt line");
   long variant=id(m,"variantId");if(!seenVariants.add(variant))throw new IllegalArgumentException("Each Admin catalogue variant can appear only once in a goods receipt");
   var selectedVariant=variants.findById(variant).filter(v->v.isActive() && v.getProduct().isActive() && v.getProduct().getArchivedAt()==null)
    .orElseThrow(()->new IllegalArgumentException("Select an active variant from a non-archived Admin product catalogue item"));
   int expected=qty(m,"expectedQuantity"),received=qty(m,"receivedQuantity"),accepted=qty(m,"acceptedQuantity"),damaged=qty(m,"damagedQuantity");
   int missing=Math.max(0,expected-received);
   if(expected<1||received<0||received>expected||accepted<0||damaged<0||received!=accepted+damaged)
    throw new IllegalArgumentException("Expected quantity must be at least received; received must equal accepted + damaged");
   BigDecimal cost=validatePurchaseUnitCost(new BigDecimal(String.valueOf(m.containsKey("unitCost") ? m.get("unitCost") : "0")),accepted);
   db.update("INSERT INTO direct_goods_receipt_items(receipt_id,variant_id,expected_quantity,received_quantity,accepted_quantity,damaged_quantity,missing_quantity,unit_cost,batch_number,serial_number) VALUES(?,?,?,?,?,?,?,?,?,?)",
    receipt,variant,expected,received,accepted,damaged,missing,cost,opt(m.get("batchNumber"),100),opt(m.get("serialNumber"),150));
  }
  return detail(receipt);
 }
 @Transactional public Map<String,Object> confirm(long id,String username){
  var hs=db.queryForList("SELECT * FROM direct_goods_receipts WHERE id=? FOR UPDATE",id);if(hs.isEmpty())throw new IllegalArgumentException("Goods receipt not found");
  Map<String,Object> h=hs.get(0);if("CONFIRMED".equals(h.get("status")))return detail(id);if(!"DRAFT".equals(h.get("status")))throw new IllegalArgumentException("Only draft receipts can be confirmed");
  Admin actor=admin(username);
  var supplier=suppliers.findById(((Number)h.get("supplier_id")).longValue())
   .orElseThrow(()->new IllegalArgumentException("Receipt supplier was not found"));
  if(!supplier.isActive())throw new IllegalArgumentException("The receipt supplier is inactive; activate it before confirming this draft");
  var location=locations.findById(((Number)h.get("location_id")).longValue())
   .orElseThrow(()->new IllegalArgumentException("Receipt inventory location was not found"));
  if(!location.isActive())throw new IllegalArgumentException("The receipt inventory location is inactive");
  var lines=db.queryForList("SELECT * FROM direct_goods_receipt_items WHERE receipt_id=? ORDER BY id FOR UPDATE",id);
  Map<Long,BigDecimal> landedUnitCosts = calculateLandedUnitCosts(h, lines);
  for(var line:lines){
   long variantId=((Number)line.get("variant_id")).longValue();
   if(variants.findById(variantId).filter(v->v.isActive() && v.getProduct().isActive() && v.getProduct().getArchivedAt()==null).isEmpty())
    throw new IllegalArgumentException("A receipt product or variant is no longer active. Reconcile the draft before confirming");
   int accepted=((Number)line.get("accepted_quantity")).intValue();if(accepted>0){
   BigDecimal landedUnitCost = landedUnitCosts.get(((Number)line.get("id")).longValue());
   inventory.receiveStockByAdminWithCost(((Number)h.get("location_id")).longValue(),((Number)line.get("variant_id")).longValue(),accepted,
    "DGRN:"+id+":"+line.get("id")+":"+h.get("idempotency_key"),actor.getId(),String.valueOf(h.get("reason")),"DIRECT_GOODS_RECEIPT",id,landedUnitCost);
  }}
  createAcceptedGoodsSupplierBill(id, h, lines, actor);
  db.update("UPDATE direct_goods_receipts SET status='CONFIRMED',confirmed_by_username=?,confirmed_at=CURRENT_TIMESTAMP WHERE id=?",actor.getUsername(),id);
  return detail(id);
 }
 @Transactional public Map<String,Object> cancel(long id,String username){
  admin(username);
  var rows=db.queryForList("SELECT status FROM direct_goods_receipts WHERE id=? FOR UPDATE",id);
  if(rows.isEmpty())throw new IllegalArgumentException("Goods receipt not found");
  String status=String.valueOf(rows.get(0).get("status"));
  if("CANCELLED".equals(status))return detail(id);
  if(!"DRAFT".equals(status))throw new IllegalArgumentException("Only a draft goods receipt can be cancelled");
  db.update("UPDATE direct_goods_receipts SET status='CANCELLED' WHERE id=?",id);
  return detail(id);
 }
 @Transactional(readOnly=true) public Map<String,Object> report(long location,LocalDate from,LocalDate to){
  if(!locations.existsById(location))throw new IllegalArgumentException("Location not found");
  if(from==null||to==null||to.isBefore(from)||from.plusDays(366).isBefore(to))throw new IllegalArgumentException("Choose a valid report date range of at most 367 days");
  var receipts=db.queryForList("SELECT r.receipt_number AS reference,s.name AS supplierName,p.name AS productName,v.variant_name AS variantName,v.sku,i.expected_quantity AS expectedQuantity,i.received_quantity AS receivedQuantity,i.accepted_quantity AS acceptedQuantity,i.damaged_quantity AS damagedQuantity,i.missing_quantity AS missingQuantity,i.unit_cost AS unitCost,(i.accepted_quantity*i.unit_cost) AS acceptedCost,r.created_by_username AS recordedBy,r.created_at AS createdAt,'RECEIPT' AS type FROM direct_goods_receipt_items i JOIN direct_goods_receipts r ON r.id=i.receipt_id JOIN suppliers s ON s.id=r.supplier_id JOIN product_variants v ON v.id=i.variant_id JOIN products p ON p.id=v.product_id WHERE r.location_id=? AND r.status='CONFIRMED' AND r.created_at>=? AND r.created_at<? ORDER BY r.created_at DESC LIMIT 500",
   location,from.atStartOfDay(),to.plusDays(1).atStartOfDay());
  var returns=db.queryForList("SELECT r.return_number AS reference,s.name AS supplierName,p.name AS productName,v.variant_name AS variantName,v.sku,0 AS expectedQuantity,i.quantity AS receivedQuantity,i.quantity AS acceptedQuantity,0 AS damagedQuantity,0 AS missingQuantity,i.unit_cost AS unitCost,-(i.quantity*i.unit_cost) AS acceptedCost,r.created_by_username AS recordedBy,r.created_at AS createdAt,'SUPPLIER_RETURN' AS type FROM direct_supplier_return_items i JOIN direct_supplier_returns r ON r.id=i.return_id JOIN suppliers s ON s.id=r.supplier_id JOIN product_variants v ON v.id=i.variant_id JOIN products p ON p.id=v.product_id WHERE r.location_id=? AND r.created_at>=? AND r.created_at<? ORDER BY r.created_at DESC LIMIT 500",
   location,from.atStartOfDay(),to.plusDays(1).atStartOfDay());
  Map<String,Object> receiptTotals=db.queryForMap("""
   SELECT COALESCE(SUM(i.accepted_quantity),0) AS acceptedQuantity,
          COALESCE(SUM(i.damaged_quantity),0) AS damagedQuantity,
          COALESCE(SUM(i.missing_quantity),0) AS missingQuantity,
          COALESCE(SUM(i.accepted_quantity*i.unit_cost),0) AS receivedCost
   FROM direct_goods_receipt_items i
   JOIN direct_goods_receipts r ON r.id=i.receipt_id
   WHERE r.location_id=? AND r.status='CONFIRMED' AND r.created_at>=? AND r.created_at<?
   """,location,from.atStartOfDay(),to.plusDays(1).atStartOfDay());
  Map<String,Object> returnTotals=db.queryForMap("""
   SELECT COALESCE(SUM(i.quantity),0) AS returnedQuantity,
          COALESCE(SUM(i.quantity*i.unit_cost),0) AS returnedCost
   FROM direct_supplier_return_items i
   JOIN direct_supplier_returns r ON r.id=i.return_id
   WHERE r.location_id=? AND r.created_at>=? AND r.created_at<?
   """,location,from.atStartOfDay(),to.plusDays(1).atStartOfDay());
  long accepted=((Number)receiptTotals.get("acceptedQuantity")).longValue();
  long returned=((Number)returnTotals.get("returnedQuantity")).longValue();
  long damaged=((Number)receiptTotals.get("damagedQuantity")).longValue();
  long missing=((Number)receiptTotals.get("missingQuantity")).longValue();
  BigDecimal receivedCost=new BigDecimal(String.valueOf(receiptTotals.get("receivedCost")));
  BigDecimal returnedCost=new BigDecimal(String.valueOf(returnTotals.get("returnedCost")));
  List<Map<String,Object>> entries=new ArrayList<>(receipts);entries.addAll(returns);
  entries.sort((x,y)->String.valueOf(y.get("createdAt")).compareTo(String.valueOf(x.get("createdAt"))));
  Map<String,Object> result=new LinkedHashMap<>();
  Map<String,Object> invoices=db.queryForMap("SELECT COALESCE(SUM(amount),0) AS invoiceAmount,COALESCE(SUM(cgst),0) AS cgst,COALESCE(SUM(sgst),0) AS sgst,COALESCE(SUM(igst),0) AS igst,COALESCE(SUM(discount),0) AS discount,COALESCE(SUM(charges),0) AS charges,COALESCE(SUM(paid_amount),0) AS paidAmount,COALESCE(SUM(credited_amount),0) AS creditedAmount,COALESCE(SUM(amount-paid_amount-credited_amount),0) AS outstandingAmount FROM supplier_bills WHERE location_id=? AND status='POSTED' AND invoice_date>=? AND invoice_date<=?",
    location,from,to);
  BigDecimal supplierPayments=db.queryForObject("SELECT COALESCE(SUM(p.amount),0) FROM supplier_payments p JOIN supplier_bills b ON b.id=p.supplier_bill_id WHERE b.location_id=? AND p.status='CONFIRMED' AND DATE(p.paid_at)>=? AND DATE(p.paid_at)<=?",
    BigDecimal.class,location,from,to);
  result.put("locationId",location);result.put("from",from);result.put("to",to);
  result.put("acceptedQuantity",accepted);result.put("returnedQuantity",returned);
  result.put("damagedQuantity",damaged);result.put("missingQuantity",missing);
  result.put("receivedCost",receivedCost);result.put("returnedCost",returnedCost);
  result.put("netProcurementCost",receivedCost.subtract(returnedCost));result.put("entries",entries);
  result.put("entriesTruncated", receipts.size() == 500 || returns.size() == 500);
  result.putAll(invoices);result.put("supplierPayments",supplierPayments == null ? BigDecimal.ZERO : supplierPayments);
  return result;
 }

 @Transactional(readOnly=true) public List<Map<String,Object>> list(long location){
  if(!locations.existsById(location))throw new IllegalArgumentException("Location not found");
  return db.queryForList("SELECT r.id,r.receipt_number AS receiptNumber,r.supplier_id AS supplierId,r.status,r.reason,r.created_at AS createdAt,s.name AS supplierName FROM direct_goods_receipts r JOIN suppliers s ON s.id=r.supplier_id WHERE r.location_id=? ORDER BY r.created_at DESC LIMIT 100",location);
 }
 @Transactional(readOnly=true) public Map<String,Object> detail(long id){
  var h=db.queryForList("SELECT r.id,r.receipt_number AS receiptNumber,r.supplier_id AS supplierId,s.name AS supplierName,r.location_id AS locationId,r.status,r.reason,r.cgst,r.sgst,r.igst,r.discount,r.charges,r.created_by_username AS createdBy,r.confirmed_by_username AS confirmedBy,r.created_at AS createdAt,r.confirmed_at AS confirmedAt FROM direct_goods_receipts r JOIN suppliers s ON s.id=r.supplier_id WHERE r.id=?",id);
  if(h.isEmpty())throw new IllegalArgumentException("Goods receipt not found");
  Map<String,Object> result=new LinkedHashMap<>(h.get(0));
  result.put("items",db.queryForList("SELECT i.id,i.variant_id AS variantId,p.name AS productName,v.variant_name AS variantName,v.sku,COALESCE(v.selling_price_override,p.price) AS sellingPrice,i.expected_quantity AS expectedQuantity,i.received_quantity AS receivedQuantity,i.accepted_quantity AS acceptedQuantity,i.damaged_quantity AS damagedQuantity,i.missing_quantity AS missingQuantity,i.unit_cost AS unitCost,i.batch_number AS batchNumber,i.serial_number AS serialNumber,COALESCE((SELECT SUM(ri.quantity) FROM direct_supplier_return_items ri JOIN direct_supplier_returns rr ON rr.id=ri.return_id WHERE rr.direct_goods_receipt_id=i.receipt_id AND ri.variant_id=i.variant_id),0) AS returnedQuantity,GREATEST(i.accepted_quantity-COALESCE((SELECT SUM(ri.quantity) FROM direct_supplier_return_items ri JOIN direct_supplier_returns rr ON rr.id=ri.return_id WHERE rr.direct_goods_receipt_id=i.receipt_id AND ri.variant_id=i.variant_id),0),0) AS returnableQuantity FROM direct_goods_receipt_items i JOIN product_variants v ON v.id=i.variant_id JOIN products p ON p.id=v.product_id WHERE i.receipt_id=? ORDER BY i.id",id));
  BigDecimal goodsSubtotal=db.queryForObject("SELECT COALESCE(SUM(accepted_quantity*unit_cost),0) FROM direct_goods_receipt_items WHERE receipt_id=?",BigDecimal.class,id);
  BigDecimal netPayable=goodsSubtotal.subtract((BigDecimal)result.get("discount")).add((BigDecimal)result.get("cgst")).add((BigDecimal)result.get("sgst")).add((BigDecimal)result.get("igst")).add((BigDecimal)result.get("charges")).setScale(2,java.math.RoundingMode.HALF_UP);
  result.put("goodsSubtotal",goodsSubtotal.setScale(2,java.math.RoundingMode.HALF_UP));result.put("netPayable",netPayable);
  List<Map<String,Object>> payable = db.queryForList("SELECT id AS supplierBillId,invoice_number AS supplierBillReference,amount AS supplierBillAmount,cgst,sgst,igst,discount,charges,paid_amount AS paidAmount,credited_amount AS creditedAmount,(amount-paid_amount-credited_amount) AS outstandingAmount FROM supplier_bills WHERE direct_goods_receipt_id=? ORDER BY id DESC LIMIT 1",id);
  result.put("supplierBill", payable.isEmpty() ? null : payable.get(0));
  return result;
 }
 private Map<Long,BigDecimal> calculateLandedUnitCosts(Map<String,Object> header,List<Map<String,Object>> lines) {
  BigDecimal goodsSubtotal=BigDecimal.ZERO;
  for(Map<String,Object> line:lines) {
   int accepted=((Number)line.get("accepted_quantity")).intValue();
   if(accepted>0) goodsSubtotal=goodsSubtotal.add(new BigDecimal(String.valueOf(line.get("unit_cost"))).multiply(BigDecimal.valueOf(accepted)));
  }
  if(goodsSubtotal.signum()<=0) return Map.of();
  BigDecimal adjustments=money(header,"cgst").add(money(header,"sgst")).add(money(header,"igst"))
   .add(money(header,"charges")).subtract(money(header,"discount"));
  Map<Long,BigDecimal> result=new LinkedHashMap<>();
  BigDecimal allocated=BigDecimal.ZERO;
  List<Map<String,Object>> acceptedLines=lines.stream()
   .filter(line->((Number)line.get("accepted_quantity")).intValue()>0).toList();
  for(int index=0;index<acceptedLines.size();index++) {
   Map<String,Object> line=acceptedLines.get(index);
   int quantity=((Number)line.get("accepted_quantity")).intValue();
   BigDecimal baseUnitCost=new BigDecimal(String.valueOf(line.get("unit_cost")));
   BigDecimal baseLine=baseUnitCost.multiply(BigDecimal.valueOf(quantity));
   BigDecimal share;
   if(index==acceptedLines.size()-1) share=adjustments.subtract(allocated);
   else {
    share=adjustments.multiply(baseLine).divide(goodsSubtotal,8,java.math.RoundingMode.HALF_UP);
    allocated=allocated.add(share);
   }
   BigDecimal landedLine=baseLine.add(share);
   if(landedLine.signum()<=0) throw new IllegalArgumentException("Landed cost allocation produced a non-positive stock cost");
   BigDecimal landedUnit=landedLine.divide(BigDecimal.valueOf(quantity),4,java.math.RoundingMode.HALF_UP);
   result.put(((Number)line.get("id")).longValue(),landedUnit);
  }
  return result;
 }

 private void createAcceptedGoodsSupplierBill(long receiptId, Map<String,Object> header,
      List<Map<String,Object>> lines, Admin actor) {
  Long existing = db.query(
      "SELECT id FROM supplier_bills WHERE direct_goods_receipt_id=? LIMIT 1",
      rs -> rs.next() ? rs.getLong("id") : null, receiptId);
  if (existing != null) return;

  BigDecimal total = BigDecimal.ZERO;
  for (Map<String,Object> line : lines) {
   int accepted = ((Number)line.get("accepted_quantity")).intValue();
   if (accepted <= 0) continue;
   BigDecimal unitCost = new BigDecimal(String.valueOf(line.get("unit_cost")));
   if (unitCost.signum() <= 0) {
    throw new IllegalArgumentException("Enter a positive unit cost for every accepted stock line before confirming the receipt");
   }
   total = total.add(unitCost.multiply(BigDecimal.valueOf(accepted)));
  }
  total = total.setScale(2, java.math.RoundingMode.HALF_UP);
  BigDecimal cgst=money(header,"cgst"),sgst=money(header,"sgst"),igst=money(header,"igst");
  BigDecimal discount=money(header,"discount"),charges=money(header,"charges");
  if (total.signum() <= 0) {
   if(cgst.signum()>0||sgst.signum()>0||igst.signum()>0||discount.signum()>0||charges.signum()>0)
    throw new IllegalArgumentException("Invoice adjustments require at least one accepted goods line");
   return;
  }
  if(discount.compareTo(total)>0)throw new IllegalArgumentException("Bill discount cannot exceed accepted goods subtotal");
  if(igst.signum()>0&&(cgst.signum()>0||sgst.signum()>0))throw new IllegalArgumentException("Use either IGST or CGST + SGST, not both");
  // unit_cost is pre-GST; bill-level tax and charges are added after the goods discount.
  total=total.subtract(discount).add(cgst).add(sgst).add(igst).add(charges).setScale(2,java.math.RoundingMode.HALF_UP);
  if (total.signum() <= 0) throw new IllegalArgumentException("Supplier payable must be greater than zero after bill adjustments");

  long supplierId = ((Number)header.get("supplier_id")).longValue();
  String receiptNumber = String.valueOf(header.get("receipt_number"));
  String invoiceNumber = receiptNumber;
  String key = "DGRN-BILL:" + receiptId;
  String fingerprint = sha256(receiptId + "|" + supplierId + "|" + total.toPlainString()+"|"+cgst+"|"+sgst+"|"+igst+"|"+discount+"|"+charges);

  db.update("""
   INSERT INTO supplier_bills
    (supplier_id,purchase_order_id,location_id,direct_goods_receipt_id,invoice_number,invoice_date,due_date,
     amount,cgst,sgst,igst,discount,charges,paid_amount,credited_amount,bill_type,status,created_by_username,idempotency_key,request_fingerprint,created_at)
   VALUES(?,NULL,?,?,?,CURRENT_DATE,NULL,?,?,?,?,?,?,0.00,0.00,'GOODS','POSTED',?,?,?,CURRENT_TIMESTAMP(6))
   """, supplierId, header.get("location_id"), receiptId, invoiceNumber, total,cgst,sgst,igst,discount,charges,
       actor.getUsername(), key, fingerprint);
  Long billId = db.queryForObject("SELECT id FROM supplier_bills WHERE idempotency_key=?", Long.class, key);
  for (Map<String,Object> line : lines) {
   int accepted = ((Number)line.get("accepted_quantity")).intValue();
   if (accepted <= 0) continue;
   BigDecimal unitCost = new BigDecimal(String.valueOf(line.get("unit_cost"))).setScale(2, java.math.RoundingMode.HALF_UP);
   BigDecimal lineAmount = unitCost.multiply(BigDecimal.valueOf(accepted)).setScale(2, java.math.RoundingMode.HALF_UP);
   db.update("""
    INSERT INTO supplier_bill_items
     (supplier_bill_id,direct_goods_receipt_item_id,variant_id,accepted_quantity,unit_cost,line_amount,created_at)
    VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP(6))
    """, billId, line.get("id"), line.get("variant_id"), accepted, unitCost, lineAmount);
  }
 }
 static BigDecimal validatePurchaseUnitCost(BigDecimal cost,int acceptedQuantity){
  if(cost==null)throw new IllegalArgumentException("A purchase unit cost is required");
  BigDecimal normalized=cost.stripTrailingZeros();
  if(cost.signum()<0)throw new IllegalArgumentException("Unit cost cannot be negative");
  // direct_goods_receipt_items.unit_cost is DECIMAL(12,2); reject excess
  // precision instead of allowing MySQL to round the receipt after preview.
  if(normalized.scale()>2 || normalized.precision()-normalized.scale()>10)
   throw new IllegalArgumentException("Purchase unit cost must fit DECIMAL(12,2) with no more than two decimal places");
  if(acceptedQuantity>0&&cost.signum()<=0)
   throw new IllegalArgumentException("Accepted stock requires a positive unit cost so its supplier payable can be recorded");
  return cost.setScale(2,java.math.RoundingMode.UNNECESSARY);
 }
 private Map<String,Object> replayReceipt(Map<String,Object> prior,String fingerprint,String actorUsername){
  Object stored=prior.get("requestFingerprint");
  if(!actorUsername.equals(String.valueOf(prior.get("createdByUsername"))) || stored==null||!fingerprint.equalsIgnoreCase(String.valueOf(stored)))
   throw new IllegalArgumentException("Goods receipt idempotency key was already used with different or unverifiable details");
  return detail(((Number)prior.get("id")).longValue());
 }
 private String receiptFingerprint(long supplier,long location,String reason,List<?> items,BigDecimal cgst,BigDecimal sgst,BigDecimal igst,BigDecimal discount,BigDecimal charges){
  List<String> lines=new ArrayList<>();
  for(Object raw:items){
   if(!(raw instanceof Map<?,?> m))throw new IllegalArgumentException("Invalid receipt line");
   long variant=id(m,"variantId");
   int expected=qty(m,"expectedQuantity"),received=qty(m,"receivedQuantity");
   int accepted=qty(m,"acceptedQuantity"),damaged=qty(m,"damagedQuantity");
   BigDecimal cost=new BigDecimal(String.valueOf(m.containsKey("unitCost")?m.get("unitCost"):"0")).setScale(2,java.math.RoundingMode.HALF_UP);
   lines.add(variant+"|"+expected+"|"+received+"|"+accepted+"|"+damaged+"|"+cost.toPlainString()+"|"+opt(m.get("batchNumber"),100)+"|"+opt(m.get("serialNumber"),150));
  }
  Collections.sort(lines);
  return sha256(supplier+"|"+location+"|"+reason+"|"+String.join(";",lines)+"|"+cgst+"|"+sgst+"|"+igst+"|"+discount+"|"+charges);
 }
 private String sha256(String value){
  try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
  catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 is unavailable",e);}
 }
 private Admin admin(String u){return admins.findByUsername(u).orElseThrow(()->new IllegalArgumentException("Admin account not found"));}
 private static BigDecimal money(Map<?,?> m,String key){
  Object raw=m.get(key);BigDecimal value;
  try{
   BigDecimal parsed=new BigDecimal(String.valueOf(raw==null?"0":raw));
   if(parsed.signum()<0)throw new IllegalArgumentException(key+" cannot be negative");
   value=parsed.setScale(2,java.math.RoundingMode.HALF_UP);
  }catch(NumberFormatException e){throw new IllegalArgumentException(key+" must be a valid amount");}
  if(value.precision()>14)throw new IllegalArgumentException(key+" must have at most 12 integer digits");
  return value;
 }
 private static long id(Map<?,?> m,String k){try{long n=Long.parseLong(String.valueOf(m.get(k)));if(n>0)return n;}catch(Exception ignored){}throw new IllegalArgumentException(k+" must be positive");}
 private static int qty(Map<?,?> m,String k){try{int n=Integer.parseInt(String.valueOf(m.get(k)));if(n>=0)return n;}catch(Exception ignored){}throw new IllegalArgumentException(k+" must be a non-negative integer");}
 private static String txt(Map<String,Object> m,String k,int max){String s=String.valueOf(m.getOrDefault(k,"")).trim();if(s.isEmpty()||s.length()>max)throw new IllegalArgumentException(k+" is required (max "+max+")");return s;}
 private static String opt(Object v,int max){String s=String.valueOf(v==null?"":v).trim();if(s.isEmpty())return null;if(s.length()>max)throw new IllegalArgumentException("Optional item field is too long");return s;}
}