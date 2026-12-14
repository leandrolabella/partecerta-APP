package br.com.devleo.partecerta.purchase;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.user.UserRepository;
import br.com.devleo.partecerta.purchase.PurchaseDtos.ReceiptInfo;

/**
 * Comprovantes de compra. Aceita foto (JPEG, PNG, WebP) ou PDF de até 5 MB. O tipo é descoberto pelos primeiros
 * bytes do arquivo, não pelo nome nem pelo Content-Type que o navegador mandou: assim um HTML renomeado para
 * ".jpg" é recusado e nunca é servido de volta como página.
 */
@Service
public class ReceiptService {

    static final int MAX_BYTES = 5 * 1024 * 1024;

    private enum FileType {
        JPEG("image/jpeg", "jpg"), PNG("image/png", "png"), WEBP("image/webp", "webp"), PDF("application/pdf", "pdf");

        final String contentType;
        final String extension;

        FileType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    /** Cota de comprovantes por conta: o banco (e o disco) é compartilhado entre todas as contas. */
    static final long MAX_BYTES_PER_USER = 200L * 1024 * 1024;

    private final PurchaseService purchaseService;
    private final PurchaseReceiptRepository receipts;
    private final UserRepository users;

    public ReceiptService(PurchaseService purchaseService, PurchaseReceiptRepository receipts, UserRepository users) {
        this.purchaseService = purchaseService;
        this.receipts = receipts;
        this.users = users;
    }

    /** Anexa o comprovante à compra, substituindo o anterior se houver. */
    @Transactional
    public ReceiptInfo attach(Long userId, Long purchaseId, MultipartFile file) {
        purchaseService.get(userId, purchaseId);
        byte[] data = read(file);
        if (data.length == 0) {
            throw ApiException.unprocessable("EMPTY_FILE", "O arquivo está vazio.");
        }
        if (data.length > MAX_BYTES) {
            throw tooLarge();
        }
        FileType type = detect(data).orElseThrow(() -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "UNSUPPORTED_FILE", "Envie uma foto (JPG, PNG ou WebP) ou um PDF."));
        String name = cleanFileName(file.getOriginalFilename(), type);
        // trava a conta: dois envios ao mesmo tempo não passam juntos da cota
        users.lockById(userId);
        if (receipts.totalBytesOfUser(userId, purchaseId) + data.length > MAX_BYTES_PER_USER) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "RECEIPT_QUOTA_EXCEEDED",
                    "Você chegou ao limite de 200 MB em comprovantes. Remova comprovantes antigos para anexar novos.");
        }

        PurchaseReceipt receipt = receipts.findById(purchaseId)
                .map(existing -> {
                    existing.replace(name, type.contentType, data);
                    return existing;
                })
                .orElseGet(() -> receipts.save(new PurchaseReceipt(purchaseId, name, type.contentType, data)));
        return new ReceiptInfo(purchaseId, receipt.getFileName(), receipt.getContentType(), receipt.getSizeBytes());
    }

    @Transactional(readOnly = true)
    public PurchaseReceipt get(Long userId, Long purchaseId) {
        purchaseService.get(userId, purchaseId);
        return receipts.findById(purchaseId)
                .orElseThrow(() -> ApiException.notFound("RECEIPT_NOT_FOUND", "Esta compra não tem comprovante."));
    }

    @Transactional
    public void remove(Long userId, Long purchaseId) {
        receipts.delete(get(userId, purchaseId));
    }

    /** Dados dos comprovantes (sem o conteúdo) das compras pedidas, por id da compra. */
    @Transactional(readOnly = true)
    public Map<Long, ReceiptInfo> infoOf(Collection<Long> purchaseIds) {
        if (purchaseIds.isEmpty()) {
            return Map.of();
        }
        return receipts.findInfo(purchaseIds).stream()
                .collect(Collectors.toMap(ReceiptInfo::purchaseId, Function.identity()));
    }

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "O arquivo passa de 5 MB.");
    }

    private static byte[] read(MultipartFile file) {
        if (file.getSize() > MAX_BYTES) {
            throw tooLarge();
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Optional<FileType> detect(byte[] d) {
        if (startsWith(d, 0, 0xFF, 0xD8, 0xFF)) {
            return Optional.of(FileType.JPEG);
        }
        if (startsWith(d, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return Optional.of(FileType.PNG);
        }
        if (startsWith(d, 0, 'R', 'I', 'F', 'F') && startsWith(d, 8, 'W', 'E', 'B', 'P')) {
            return Optional.of(FileType.WEBP);
        }
        if (startsWith(d, 0, '%', 'P', 'D', 'F', '-')) {
            return Optional.of(FileType.PDF);
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] data, int offset, int... expected) {
        if (data.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((data[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }

    /** Só o nome (sem pasta), sem caracteres de controle, até 255 caracteres e com a extensão do tipo real. */
    static String cleanFileName(String original, FileType type) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.codePoints()
                .filter(c -> !Character.isISOControl(c) && c != '"')
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString().strip();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        if (base.isBlank()) {
            base = "comprovante";
        }
        String suffix = "." + type.extension;
        int maxBase = 255 - suffix.length();
        if (base.length() > maxBase) {
            int[] cps = base.codePoints().limit(maxBase).toArray();
            base = new String(cps, 0, cps.length);
            while (base.length() > maxBase) {
                base = base.substring(0, base.length() - 1);
            }
        }
        return base + suffix;
    }
}
