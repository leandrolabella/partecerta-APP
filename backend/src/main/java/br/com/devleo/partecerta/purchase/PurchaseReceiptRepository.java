package br.com.devleo.partecerta.purchase;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import br.com.devleo.partecerta.purchase.PurchaseDtos.ReceiptInfo;

public interface PurchaseReceiptRepository extends JpaRepository<PurchaseReceipt, Long> {

    /** Só os dados do arquivo, sem carregar o conteúdo. */
    @Query("""
            select new br.com.devleo.partecerta.purchase.PurchaseDtos$ReceiptInfo(
                r.purchaseId, r.fileName, r.contentType, r.sizeBytes)
            from PurchaseReceipt r where r.purchaseId in :purchaseIds
            """)
    List<ReceiptInfo> findInfo(Collection<Long> purchaseIds);

    /** Soma dos comprovantes da conta, sem contar o da compra {@code exceptPurchaseId} (que vai ser trocado). */
    @Query("""
            select coalesce(sum(r.sizeBytes), 0) from PurchaseReceipt r, Purchase p
            where p.id = r.purchaseId and p.card.user.id = :userId and r.purchaseId <> :exceptPurchaseId
            """)
    long totalBytesOfUser(Long userId, Long exceptPurchaseId);
}
