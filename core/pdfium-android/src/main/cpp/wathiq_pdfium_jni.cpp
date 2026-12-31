// JNI bridge for the PDFium technical spike (Phase 4, batches 0-1, 2B).
//
// Scope: library init/release, open a document from a seekable file
// descriptor via FPDF_LoadCustomDocument + pread64 (no full-file copy),
// page count, page size, page rendering to ARGB pixels, per-page text
// search returning match rectangles, annotated-copy export (real
// /Ink, /Square, /Highlight annotations via FPDF_SaveAsCopy to a
// separate destination descriptor, rolled back in memory afterwards),
// page-image listing / pixel and raw extraction / JPEG replacement,
// per-character text extraction, plain copy save, real text-layer
// insertion (CID TrueType text objects, in-memory only, rolled back
// on any failure), session-less creation of a new PDF from JPEG
// pages embedded unchanged as DCTDecode streams (scanner output),
// and deterministic
// close. Since batch 2B every call arrives exclusively from the single
// PdfiumActor thread; the global recursive
// mutex below is a second line of defence that also serializes any
// hypothetical direct caller, so no FPDF call can race another.
//
// Ownership: the native side dup()s the descriptor passed from Kotlin and
// owns the duplicate until close. Kotlin keeps owning its
// ParcelFileDescriptor and closes it after native close. Handles exposed to
// Kotlin are opaque registry tokens, never raw PDFium pointers, so use
// after close returns an error instead of touching freed memory.

#include <jni.h>

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>
#include <stdexcept>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <sys/stat.h>
#include <unordered_map>
#include <utility>
#include <unistd.h>
#include <vector>

#include "fpdfview.h"

// fpdf_text.h is not vendored (only fpdfview.h is, which already defines
// FPDF_TEXTPAGE, FPDF_SCHHANDLE and FPDF_WIDESTRING), and this bridge is
// the only file that may change, so the text-search entry points are
// declared here with their exact upstream signatures (fpdf_text.h,
// chromium/8244, matching the pinned libpdfium.so; every symbol below was
// verified exported from that library). If fpdf_text.h is ever vendored,
// delete this block and include it instead; do not keep both.
extern "C" {

// Search flags from fpdf_text.h; Kotlin passes these same values.
constexpr unsigned long kSearchMatchCase = 0x00000001UL;       // FPDF_MATCHCASE
constexpr unsigned long kSearchMatchWholeWord = 0x00000002UL;  // FPDF_MATCHWHOLEWORD
constexpr unsigned long kSearchConsecutive = 0x00000004UL;     // FPDF_CONSECUTIVE

FPDF_EXPORT FPDF_TEXTPAGE FPDF_CALLCONV FPDFText_LoadPage(FPDF_PAGE page);
FPDF_EXPORT void FPDF_CALLCONV FPDFText_ClosePage(FPDF_TEXTPAGE text_page);
FPDF_EXPORT FPDF_SCHHANDLE FPDF_CALLCONV FPDFText_FindStart(
        FPDF_TEXTPAGE text_page, FPDF_WIDESTRING findwhat,
        unsigned long flags, int start_index);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFText_FindNext(FPDF_SCHHANDLE handle);
FPDF_EXPORT int FPDF_CALLCONV FPDFText_GetSchResultIndex(
        FPDF_SCHHANDLE handle);
FPDF_EXPORT int FPDF_CALLCONV FPDFText_GetSchCount(FPDF_SCHHANDLE handle);
FPDF_EXPORT void FPDF_CALLCONV FPDFText_FindClose(FPDF_SCHHANDLE handle);
FPDF_EXPORT int FPDF_CALLCONV FPDFText_CountRects(FPDF_TEXTPAGE text_page,
                                                  int start_index, int count);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFText_GetRect(FPDF_TEXTPAGE text_page,
                                                     int rect_index,
                                                     double* left, double* top,
                                                     double* right,
                                                     double* bottom);

}  // extern "C"

// fpdf_annot.h / fpdf_edit.h / fpdf_save.h are likewise not vendored;
// the annotation, path-object and save entry points used by the
// annotated export are declared here with their exact upstream
// signatures (chromium/8244, matching the pinned libpdfium.so; every
// symbol below was verified exported from all four ABI libraries).
// FS_RECTF, FS_POINTF and FS_QUADPOINTSF already come from fpdfview.h.
// If those headers are ever vendored, delete this block and include
// them instead; do not keep both.
extern "C" {

constexpr FPDF_ANNOTATION_SUBTYPE kAnnotSquare = 5;      // FPDF_ANNOT_SQUARE
constexpr FPDF_ANNOTATION_SUBTYPE kAnnotHighlight = 9;   // FPDF_ANNOT_HIGHLIGHT
constexpr FPDF_ANNOTATION_SUBTYPE kAnnotInk = 15;        // FPDF_ANNOT_INK
constexpr int kAnnotFlagPrint = 1 << 2;                  // FPDF_ANNOT_FLAG_PRINT
constexpr int kAnnotColorTypeColor = 0;                  // FPDFANNOT_COLORTYPE_Color
constexpr int kAnnotColorTypeInterior = 1;               // FPDFANNOT_COLORTYPE_InteriorColor
constexpr int kFillModeNone = 0;                         // FPDF_FILLMODE_NONE
constexpr int kLineCapRound = 1;                         // FPDF_LINECAP_ROUND
constexpr int kLineJoinRound = 1;                        // FPDF_LINEJOIN_ROUND
constexpr FPDF_DWORD kSaveNoIncremental = 1UL << 1;      // FPDF_NO_INCREMENTAL

FPDF_EXPORT FPDF_ANNOTATION FPDF_CALLCONV FPDFPage_CreateAnnot(
        FPDF_PAGE page, FPDF_ANNOTATION_SUBTYPE subtype);
FPDF_EXPORT int FPDF_CALLCONV FPDFPage_GetAnnotIndex(
        FPDF_PAGE page, FPDF_ANNOTATION annot);
FPDF_EXPORT void FPDF_CALLCONV FPDFPage_CloseAnnot(FPDF_ANNOTATION annot);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPage_RemoveAnnot(
        FPDF_PAGE page, int index);
FPDF_EXPORT int FPDF_CALLCONV FPDFAnnot_AddInkStroke(
        FPDF_ANNOTATION annot, const FS_POINTF* points, size_t point_count);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_AppendObject(
        FPDF_ANNOTATION annot, FPDF_PAGEOBJECT obj);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_SetColor(
        FPDF_ANNOTATION annot, int type, unsigned int r, unsigned int g,
        unsigned int b, unsigned int a);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_AppendAttachmentPoints(
        FPDF_ANNOTATION annot, const FS_QUADPOINTSF* quad_points);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_SetRect(
        FPDF_ANNOTATION annot, const FS_RECTF* rect);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_SetBorder(
        FPDF_ANNOTATION annot, float horizontal_radius,
        float vertical_radius, float border_width);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_SetFlags(
        FPDF_ANNOTATION annot, int flags);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFAnnot_SetAP(
        FPDF_ANNOTATION annot, int appearance_mode, FPDF_WIDESTRING value);

FPDF_EXPORT FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPageObj_CreateNewPath(
        float x, float y);
FPDF_EXPORT void FPDF_CALLCONV FPDFPageObj_Destroy(FPDF_PAGEOBJECT page_object);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetStrokeColor(
        FPDF_PAGEOBJECT page_object, unsigned int r, unsigned int g,
        unsigned int b, unsigned int a);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetStrokeWidth(
        FPDF_PAGEOBJECT page_object, float width);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetLineJoin(
        FPDF_PAGEOBJECT page_object, int line_join);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetLineCap(
        FPDF_PAGEOBJECT page_object, int line_cap);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPath_LineTo(
        FPDF_PAGEOBJECT path, float x, float y);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPath_SetDrawMode(
        FPDF_PAGEOBJECT path, int fillmode, FPDF_BOOL stroke);

// FPDF_FILEWRITE from fpdf_save.h (version must be 1).
struct FPDF_FILEWRITE_ {
    int version;
    int (*WriteBlock)(struct FPDF_FILEWRITE_* self, const void* data,
                      unsigned long size);
};
typedef struct FPDF_FILEWRITE_ FPDF_FILEWRITE;

FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDF_SaveAsCopy(
        FPDF_DOCUMENT document, FPDF_FILEWRITE* file_write, FPDF_DWORD flags);

// Page-management entry points (fpdf_edit.h), same provenance as above:
// verified exported from all four pinned ABI libraries. ImportPagesByIndex
// performs a real page import (content streams, resources, annotations
// and links are copied by PDFium), never a re-render.
FPDF_EXPORT FPDF_DOCUMENT FPDF_CALLCONV FPDF_CreateNewDocument();
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDF_ImportPagesByIndex(
        FPDF_DOCUMENT dest_doc, FPDF_DOCUMENT src_doc,
        const int* page_indices, int length, int index);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDF_CopyViewerPreferences(
        FPDF_DOCUMENT dest_doc, FPDF_DOCUMENT src_doc);
FPDF_EXPORT int FPDF_CALLCONV FPDFPage_GetRotation(FPDF_PAGE page);
FPDF_EXPORT void FPDF_CALLCONV FPDFPage_SetRotation(FPDF_PAGE page,
                                                    int rotate);

}  // extern "C"

// fpdf_edit.h (page objects / image objects) and the character-level
// part of fpdf_text.h are likewise not vendored; the entry points used
// by the image and text-extraction calls below are declared here with
// their exact upstream signatures (fpdf_edit.h / fpdf_text.h,
// chromium/8244, matching the pinned libpdfium.so; every symbol below
// was verified exported from all four ABI libraries). If those headers
// are ever vendored, delete this block and include them instead; do
// not keep both.
extern "C" {

constexpr int kPageObjTypeImage = 3;  // FPDF_PAGEOBJ_IMAGE

FPDF_EXPORT int FPDF_CALLCONV FPDFPage_CountObjects(FPDF_PAGE page);
FPDF_EXPORT FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPage_GetObject(
        FPDF_PAGE page, int index);
FPDF_EXPORT int FPDF_CALLCONV FPDFPageObj_GetType(
        FPDF_PAGEOBJECT page_object);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_GetBounds(
        FPDF_PAGEOBJECT page_object, float* left, float* bottom,
        float* right, float* top);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_HasTransparency(
        FPDF_PAGEOBJECT page_object);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPage_GenerateContent(
        FPDF_PAGE page);

// FPDF_IMAGEOBJ_METADATA from fpdf_edit.h.
struct FPDF_IMAGEOBJ_METADATA {
    unsigned int width;
    unsigned int height;
    float horizontal_dpi;
    float vertical_dpi;
    unsigned int bits_per_pixel;
    int colorspace;
    int marked_content_id;
};

FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFImageObj_GetImageMetadata(
        FPDF_PAGEOBJECT image_object, FPDF_PAGE page,
        FPDF_IMAGEOBJ_METADATA* metadata);
FPDF_EXPORT int FPDF_CALLCONV FPDFImageObj_GetImageDataRaw(
        FPDF_PAGEOBJECT image_object, void* buffer, unsigned long buflen);
FPDF_EXPORT int FPDF_CALLCONV FPDFImageObj_GetImageFilterCount(
        FPDF_PAGEOBJECT image_object);
FPDF_EXPORT unsigned long FPDF_CALLCONV FPDFImageObj_GetImageFilter(
        FPDF_PAGEOBJECT image_object, int index, char* buffer,
        unsigned long buflen);
FPDF_EXPORT FPDF_BITMAP FPDF_CALLCONV FPDFImageObj_GetBitmap(
        FPDF_PAGEOBJECT image_object);
// NOTE: despite the name, the pinned library's
// FPDFImageObj_LoadJpegFileInline takes an FPDF_FILEACCESS* (like
// FPDFImageObj_LoadJpegFile), not a data/size pair: "inline" means
// the JPEG stream is embedded as-is (DCTDecode) instead of being
// decoded. Verified against the pinned libpdfium.so by calling it
// both ways on the host: the data/size form crashes inside
// PDFium (it reads the JPEG bytes as a file-access struct), the
// FPDF_FILEACCESS form loads and embeds the JPEG unchanged.
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFImageObj_LoadJpegFileInline(
        FPDF_PAGE* pages, int nCount, FPDF_PAGEOBJECT image_object,
        FPDF_FILEACCESS* file_access);

// New-page / new-image-object entry points for creating a PDF from
// JPEG pages (fpdf_edit.h), same provenance as above: verified
// exported from all four pinned ABI libraries. FPDFPage_New inserts
// a page of width x height PDF points at page_index (the returned
// page is closed with FPDF_ClosePage, the document keeps it);
// FPDFPageObj_NewImageObj creates an image object owned by the
// caller until FPDFPage_InsertObject takes it (or
// FPDFPageObj_Destroy); FPDFPageObj_SetMatrix sets the matrix that
// maps the image unit square into page space.
FPDF_EXPORT FPDF_PAGE FPDF_CALLCONV FPDFPage_New(
        FPDF_DOCUMENT document, int page_index, double width,
        double height);
FPDF_EXPORT FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPageObj_NewImageObj(
        FPDF_DOCUMENT document);
// NOTE: FPDFPageObj_SetMatrix takes an FS_MATRIX* in the pinned
// library, not six doubles: verified on the host, where the
// six-double form produced a garbage content-stream matrix and
// the FS_MATRIX form produced exactly the requested cm operator.
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetMatrix(
        FPDF_PAGEOBJECT page_object, const FS_MATRIX* matrix);

// Text-layer entry points (fpdf_edit.h), same provenance as above:
// verified exported from all four pinned ABI libraries.
// FPDFPageObj_Transform returns void upstream (it cannot fail).
// FPDFPage_RemoveObject does not destroy the removed object; the
// caller must FPDFPageObj_Destroy it. FPDF_FONT and
// FPDF_TEXT_RENDERMODE already come from fpdfview.h.
constexpr int kFontTypeTrueType = 2;   // FPDF_FONT_TRUETYPE
constexpr int kFillModeAlternate = 1;  // FPDF_FILLMODE_ALTERNATE

FPDF_EXPORT FPDF_FONT FPDF_CALLCONV FPDFText_LoadFont(
        FPDF_DOCUMENT document, const uint8_t* data, uint32_t size,
        int font_type, FPDF_BOOL cid);
FPDF_EXPORT void FPDF_CALLCONV FPDFFont_Close(FPDF_FONT font);
FPDF_EXPORT FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPageObj_CreateTextObj(
        FPDF_DOCUMENT document, FPDF_FONT font, float font_size);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFText_SetText(
        FPDF_PAGEOBJECT text_object, FPDF_WIDESTRING text);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFTextObj_SetTextRenderMode(
        FPDF_PAGEOBJECT text, FPDF_TEXT_RENDERMODE render_mode);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPageObj_SetFillColor(
        FPDF_PAGEOBJECT page_object, unsigned int r, unsigned int g,
        unsigned int b, unsigned int a);
FPDF_EXPORT void FPDF_CALLCONV FPDFPageObj_Transform(
        FPDF_PAGEOBJECT page_object, double a, double b, double c,
        double d, double e, double f);
FPDF_EXPORT FPDF_PAGEOBJECT FPDF_CALLCONV FPDFPageObj_CreateNewRect(
        float x, float y, float w, float h);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPage_InsertObject(
        FPDF_PAGE page, FPDF_PAGEOBJECT page_object);
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFPage_RemoveObject(
        FPDF_PAGE page, FPDF_PAGEOBJECT page_object);

FPDF_EXPORT int FPDF_CALLCONV FPDFText_CountChars(FPDF_TEXTPAGE text_page);
FPDF_EXPORT unsigned int FPDF_CALLCONV FPDFText_GetUnicode(
        FPDF_TEXTPAGE text_page, int index);
// NOTE: upstream order is (left, right, bottom, top) -- unlike
// FPDFText_GetRect's (left, top, right, bottom).
FPDF_EXPORT FPDF_BOOL FPDF_CALLCONV FPDFText_GetCharBox(
        FPDF_TEXTPAGE text_page, int index, double* left, double* right,
        double* bottom, double* top);

}  // extern "C"

namespace {

// Error codes returned to Kotlin; kept in sync with PdfiumError.kt.
constexpr jint kErrNone = 0;
constexpr jint kErrUnknown = 1;
constexpr jint kErrFile = 2;
constexpr jint kErrFormat = 3;
constexpr jint kErrPassword = 4;
constexpr jint kErrSecurity = 5;
constexpr jint kErrInvalidHandle = 100;
constexpr jint kErrTooLarge = 101;
constexpr jint kErrIo = 102;

// Render bounds: each side 1..4096 px and at most 16 Mi pixels total, so
// the bitmap, the conversion buffer and the returned jintArray each stay
// bounded (64 MiB at the cap) regardless of what Kotlin asks for.
constexpr jint kMaxRenderDimension = 4096;
constexpr int64_t kMaxRenderPixels = 16LL * 1024 * 1024;

// Search bounds: query length in UTF-16 code units, matches returned per
// page, rectangles kept per match and in total. Anything beyond a bound
// sets the result's truncated flag instead of growing without limit, so a
// one-letter query on a dense page stays bounded (worst case result is
// 2 + 512 + 4096*4 floats, about 68 KiB). The query cap must match
// Kotlin's PDFIUM_SEARCH_MAX_QUERY_LENGTH and the reader UI limit (1024);
// a lower native cap would fail otherwise-valid long queries outright.
constexpr jint kMaxSearchQueryChars = 1024;
constexpr int kMaxSearchMatches = 512;
constexpr int kMaxSearchRectsPerMatch = 64;
constexpr int kMaxSearchRectsTotal = 4096;
constexpr unsigned long kSearchKnownFlags =
        kSearchMatchCase | kSearchMatchWholeWord | kSearchConsecutive;

struct Session {
    FPDF_DOCUMENT document = nullptr;
    FPDF_FILEACCESS fileAccess{};
    int fd = -1;              // dup()ed descriptor owned by this session.
    int64_t fileSize = 0;
};

// One recursive mutex guards the registry, session state, init refcount
// and every FPDF call. Recursive because open registers its session while
// still holding the lock across FPDF_LoadCustomDocument; the GetBlock
// callback never takes this mutex, so it cannot deadlock.
std::recursive_mutex gMutex;
std::unordered_map<jlong, std::shared_ptr<Session>> gSessions;
jlong gNextToken = 1;
int gInitRefCount = 0;
bool gLibraryInitialized = false;
int gActiveOperations = 0;
thread_local jint gLastError = kErrNone;

// Assumption: PDFium invokes GetBlock synchronously on the calling thread
// during FPDF_LoadCustomDocument/page operations and does not retain
// fileAccess/m_Param after FPDF_CloseDocument. Session is heap-stable and
// kept alive by the registry/shared_ptr until close returns. GetBlock must
// never take gMutex or re-enter the actor/JNI, or it would deadlock.
int GetBlock(void* param, unsigned long position, unsigned char* buffer,
             unsigned long size) {
    auto* session = static_cast<Session*>(param);
    if (session == nullptr || session->fd < 0 || buffer == nullptr) return 0;
    const int64_t pos = static_cast<int64_t>(position);
    const int64_t len = static_cast<int64_t>(size);
    if (pos < 0 || len < 0 || pos > session->fileSize ||
        len > session->fileSize - pos) {
        return 0;
    }
    int64_t done = 0;
    while (done < len) {
        const ssize_t read = pread64(session->fd, buffer + done,
                                     static_cast<size_t>(len - done),
                                     static_cast<off64_t>(pos + done));
        if (read < 0) {
            if (errno == EINTR) continue;
            return 0;
        }
        if (read == 0) return 0;  // Unexpected EOF: truncated file.
        done += read;
    }
    return 1;
}

// FPDF_FILEACCESS over an in-memory JPEG buffer, for
// FPDFImageObj_LoadJpegFileInline. The buffer and this struct must
// outlive the call; PDFium reads through m_GetBlock synchronously
// and does not retain either afterwards.
struct MemoryFileAccess {
    FPDF_FILEACCESS base;
    const uint8_t* data;
    size_t size;
};

int MemoryGetBlock(void* param, unsigned long position,
                   unsigned char* buffer, unsigned long size) {
    auto* access = static_cast<MemoryFileAccess*>(param);
    if (access == nullptr || buffer == nullptr ||
        position > access->size || size > access->size - position) {
        return 0;
    }
    std::memcpy(buffer, access->data + position,
                static_cast<size_t>(size));
    return 1;
}

void InitMemoryFileAccess(MemoryFileAccess& access, const uint8_t* data,
                          size_t size) {
    access.base.m_FileLen = static_cast<unsigned long>(size);
    access.base.m_GetBlock = &MemoryGetBlock;
    access.base.m_Param = &access;
    access.data = data;
    access.size = size;
}

jint MapPdfiumError(unsigned long error) {
    switch (error) {
        case FPDF_ERR_SUCCESS: return kErrNone;
        case FPDF_ERR_FILE: return kErrFile;
        case FPDF_ERR_FORMAT: return kErrFormat;
        case FPDF_ERR_PASSWORD: return kErrPassword;
        case FPDF_ERR_SECURITY: return kErrSecurity;
        default: return kErrUnknown;
    }
}

// Returns shared ownership: the Session object stays alive for the whole
// call even if another thread closes the token concurrently. Callers must
// still hold gMutex while touching session->document/fd so close cannot
// free the FPDF document underneath a concurrent page-count.
std::shared_ptr<Session> Lookup(jlong token) {
    auto it = gSessions.find(token);
    return it == gSessions.end() ? nullptr : it->second;
}

// Caller must hold gMutex. Destroys only when no lease, document or
// operation remains; called after release and after close so an early
// release cannot strand an initialized library or force re-init over
// live documents.
void MaybeDestroyLibraryLocked() {
    if (gLibraryInitialized && gInitRefCount == 0 && gSessions.empty() &&
        gActiveOperations == 0) {
        FPDF_DestroyLibrary();
        gLibraryInitialized = false;
    }
}

void WipePassword(std::string& password) {
    volatile char* bytes = password.empty() ? nullptr : password.data();
    for (size_t i = 0; i < password.size(); ++i) bytes[i] = 0;
}

// RAII form of the ++/--gActiveOperations pattern used by the calls above:
// the counter stays raised for a whole multi-call FPDF sequence (page load,
// bitmap create/render/destroy, page close) on every exit path, so
// MaybeDestroyLibraryLocked can never destroy the library mid-sequence.
// Caller must hold gMutex, as for every gActiveOperations access.
struct ActiveOperation {
    ActiveOperation() { ++gActiveOperations; }
    ~ActiveOperation() { --gActiveOperations; }
    ActiveOperation(const ActiveOperation&) = delete;
    ActiveOperation& operator=(const ActiveOperation&) = delete;
};

// Owns a loaded page / created bitmap until scope exit. Declare the
// ActiveOperation first, then PageGuard, then BitmapGuard, so destruction
// runs bitmap -> page -> counter decrement, all still under gMutex.
struct PageGuard {
    FPDF_PAGE page = nullptr;
    ~PageGuard() {
        if (page != nullptr) FPDF_ClosePage(page);
    }
    PageGuard(const PageGuard&) = delete;
    PageGuard& operator=(const PageGuard&) = delete;
    PageGuard() = default;
};

// Same RAII pattern for the text layer. Declare in the order
// ActiveOperation, PageGuard, TextPageGuard, SearchGuard so destruction
// runs search handle -> text page -> page -> counter, all under gMutex:
// FPDFText_FindClose before FPDFText_ClosePage before FPDF_ClosePage.
struct TextPageGuard {
    FPDF_TEXTPAGE textPage = nullptr;
    ~TextPageGuard() {
        if (textPage != nullptr) FPDFText_ClosePage(textPage);
    }
    TextPageGuard(const TextPageGuard&) = delete;
    TextPageGuard& operator=(const TextPageGuard&) = delete;
    TextPageGuard() = default;
};

struct SearchGuard {
    FPDF_SCHHANDLE search = nullptr;
    ~SearchGuard() {
        if (search != nullptr) FPDFText_FindClose(search);
    }
    SearchGuard(const SearchGuard&) = delete;
    SearchGuard& operator=(const SearchGuard&) = delete;
    SearchGuard() = default;
};

struct BitmapGuard {
    FPDF_BITMAP bitmap = nullptr;
    ~BitmapGuard() {
        if (bitmap != nullptr) FPDFBitmap_Destroy(bitmap);
    }
    BitmapGuard(const BitmapGuard&) = delete;
    BitmapGuard& operator=(const BitmapGuard&) = delete;
    BitmapGuard() = default;
};

// Caller must hold gMutex and an ActiveOperation. Returns true only when
// pageIndex addresses a page of the session's document.
bool PageIndexInBounds(const std::shared_ptr<Session>& session,
                       jint pageIndex) {
    const int count = FPDF_GetPageCount(session->document);
    return pageIndex >= 0 && pageIndex < count;
}

// Classified error for a failed FPDF_LoadPage; never reports success.
jint LoadPageError() {
    const jint mapped = MapPdfiumError(FPDF_GetLastError());
    return mapped == kErrNone ? kErrUnknown : mapped;
}

// --- Annotated export -------------------------------------------------

// Caps mirrored in Kotlin (PdfiumActor.kt); native re-validates all.
constexpr jint kMaxExportAnnotations = 10000;
constexpr jint kMaxExportPointsPerInk = 100000;
constexpr int64_t kMaxExportTotalPoints = 1000000;
constexpr float kMaxExportStrokeWidth = 144.0f;
constexpr jint kExportKindInk = 1;
constexpr jint kExportKindRectangle = 2;
constexpr jint kExportKindHighlight = 3;

struct ExportAnnotation {
    jint kind = 0;
    jint pageIndex = 0;
    uint32_t argb = 0;
    uint32_t fillArgb = 0;
    bool hasFill = false;
    float strokeWidth = 0;
    std::vector<FS_POINTF> points;  // Ink only.
    FS_RECTF rect{};                // Rectangle/highlight only.
};

struct AnnotGuard {
    FPDF_ANNOTATION annot = nullptr;
    ~AnnotGuard() {
        if (annot != nullptr) FPDFPage_CloseAnnot(annot);
    }
    AnnotGuard(const AnnotGuard&) = delete;
    AnnotGuard& operator=(const AnnotGuard&) = delete;
    AnnotGuard() = default;
};

// Owns a created path object until FPDFAnnot_AppendObject takes it.
struct PathObjGuard {
    FPDF_PAGEOBJECT obj = nullptr;
    ~PathObjGuard() {
        if (obj != nullptr) FPDFPageObj_Destroy(obj);
    }
    PathObjGuard(const PathObjGuard&) = delete;
    PathObjGuard& operator=(const PathObjGuard&) = delete;
    PathObjGuard() = default;
};

// Appearance stream for rectangle/highlight: PDFium does not
// generate one for /Square (verified by rendering), and appearance
// objects are only supported for ink/stamp, so the normal appearance
// is written directly as a small content stream in absolute page
// coordinates. FPDFAnnot_SetAP derives the ExtGState opacity from
// the annotation color alpha; a differing fill alpha therefore only
// survives in the /IC dictionary entry, not in this appearance.
bool SetRectAppearance(FPDF_ANNOTATION annot, const ExportAnnotation& item) {
    char stream[512];
    const float x = item.rect.left;
    const float y = item.rect.bottom;
    const float w = item.rect.right - item.rect.left;
    const float h = item.rect.top - item.rect.bottom;
    auto channel = [](uint32_t argb, int shift) {
        return static_cast<double>((argb >> shift) & 0xFFu) / 255.0;
    };
    int length;
    if (item.kind == kExportKindHighlight) {
        length = snprintf(
                stream, sizeof(stream),
                "%.4f %.4f %.4f rg %.3f %.3f %.3f %.3f re f",
                channel(item.argb, 16), channel(item.argb, 8),
                channel(item.argb, 0), x, y, w, h);
    } else if (item.hasFill) {
        length = snprintf(
                stream, sizeof(stream),
                "%.4f %.4f %.4f rg %.3f %.3f %.3f %.3f re f "
                "%.4f %.4f %.4f RG %.3f w %.3f %.3f %.3f %.3f re S",
                channel(item.fillArgb, 16), channel(item.fillArgb, 8),
                channel(item.fillArgb, 0), x, y, w, h,
                channel(item.argb, 16), channel(item.argb, 8),
                channel(item.argb, 0), item.strokeWidth, x, y, w, h);
    } else {
        length = snprintf(
                stream, sizeof(stream),
                "%.4f %.4f %.4f RG %.3f w %.3f %.3f %.3f %.3f re S",
                channel(item.argb, 16), channel(item.argb, 8),
                channel(item.argb, 0), item.strokeWidth, x, y, w, h);
    }
    if (length <= 0 || length >= static_cast<int>(sizeof(stream))) {
        return false;
    }
    std::vector<FPDF_WCHAR> wide;
    wide.reserve(static_cast<size_t>(length) + 1);
    for (int i = 0; i < length; ++i) {
        wide.push_back(static_cast<FPDF_WCHAR>(
                static_cast<unsigned char>(stream[i])));
    }
    wide.push_back(0);
    return FPDFAnnot_SetAP(annot, 0 /* FPDF_ANNOT_APPEARANCEMODE_NORMAL */,
                           wide.data()) != 0;
}

bool SetAnnotColor(FPDF_ANNOTATION annot, int type, uint32_t argb) {
    return FPDFAnnot_SetColor(
            annot, type, (argb >> 16) & 0xFFu, (argb >> 8) & 0xFFu,
            argb & 0xFFu, (argb >> 24) & 0xFFu) != 0;
}

// Creates and configures one annotation on |page|. As soon as the
// annotation exists its index is stored in |indexOut| (>= 0) so the
// caller can roll it back even when a later configuration step fails.
// Caller must hold gMutex and an ActiveOperation.
bool AddExportAnnotation(FPDF_PAGE page, const ExportAnnotation& item,
                         int* indexOut) {
    *indexOut = -1;
    const FPDF_ANNOTATION_SUBTYPE subtype =
            item.kind == kExportKindInk ? kAnnotInk
            : item.kind == kExportKindRectangle ? kAnnotSquare
                                                : kAnnotHighlight;
    AnnotGuard guard;
    guard.annot = FPDFPage_CreateAnnot(page, subtype);
    if (guard.annot == nullptr) return false;
    *indexOut = FPDFPage_GetAnnotIndex(page, guard.annot);
    if (*indexOut < 0) return false;
    FPDF_ANNOTATION annot = guard.annot;

    if (!FPDFAnnot_SetFlags(annot, kAnnotFlagPrint)) return false;

    if (item.kind == kExportKindInk) {
        // Bounding rect from the points, padded for the stroke.
        float left = item.points[0].x, right = item.points[0].x;
        float bottom = item.points[0].y, top = item.points[0].y;
        for (const FS_POINTF& point : item.points) {
            left = std::min(left, point.x);
            right = std::max(right, point.x);
            bottom = std::min(bottom, point.y);
            top = std::max(top, point.y);
        }
        const float pad = item.strokeWidth / 2.0f + 1.0f;
        const FS_RECTF rect{left - pad, top + pad, right + pad, bottom - pad};
        // Color/border before any appearance stream exists:
        // FPDFAnnot_SetColor fails once an AP is defined and
        // FPDFAnnot_SetBorder removes an existing AP.
        if (!FPDFAnnot_SetRect(annot, &rect)) return false;
        if (!SetAnnotColor(annot, kAnnotColorTypeColor, item.argb)) {
            return false;
        }
        if (!FPDFAnnot_SetBorder(annot, 0, 0, item.strokeWidth)) return false;
        if (FPDFAnnot_AddInkStroke(annot, item.points.data(),
                                   item.points.size()) < 0) {
            return false;
        }
        // Appearance stream: the same polyline as a path object in
        // absolute page coordinates, so the stroke shows even in
        // viewers that do not regenerate appearances from /InkList.
        PathObjGuard path;
        path.obj = FPDFPageObj_CreateNewPath(item.points[0].x,
                                             item.points[0].y);
        if (path.obj == nullptr) return false;
        if (item.points.size() == 1) {
            // Zero-length segment with a round cap renders as a dot.
            if (!FPDFPath_LineTo(path.obj, item.points[0].x,
                                 item.points[0].y)) {
                return false;
            }
        } else {
            for (size_t i = 1; i < item.points.size(); ++i) {
                if (!FPDFPath_LineTo(path.obj, item.points[i].x,
                                     item.points[i].y)) {
                    return false;
                }
            }
        }
        if (!FPDFPageObj_SetStrokeColor(
                    path.obj, (item.argb >> 16) & 0xFFu,
                    (item.argb >> 8) & 0xFFu, item.argb & 0xFFu,
                    (item.argb >> 24) & 0xFFu) ||
            !FPDFPageObj_SetStrokeWidth(path.obj, item.strokeWidth) ||
            !FPDFPageObj_SetLineCap(path.obj, kLineCapRound) ||
            !FPDFPageObj_SetLineJoin(path.obj, kLineJoinRound) ||
            !FPDFPath_SetDrawMode(path.obj, kFillModeNone, 1)) {
            return false;
        }
        if (!FPDFAnnot_AppendObject(annot, path.obj)) return false;
        path.obj = nullptr;  // Owned by the annotation now.
        return true;
    }

    if (!FPDFAnnot_SetRect(annot, &item.rect)) return false;
    if (!SetAnnotColor(annot, kAnnotColorTypeColor, item.argb)) return false;
    if (item.kind == kExportKindRectangle) {
        if (item.hasFill &&
            !SetAnnotColor(annot, kAnnotColorTypeInterior, item.fillArgb)) {
            return false;
        }
        if (!FPDFAnnot_SetBorder(annot, 0, 0, item.strokeWidth)) return false;
        // Appearance last: SetColor fails and SetBorder removes an
        // existing AP.
        return SetRectAppearance(annot, item);
    }
    // Highlight quadpoints: top-left, top-right, bottom-left,
    // bottom-right (ISO 32000 QuadPoints order).
    const FS_QUADPOINTSF quad{item.rect.left, item.rect.top,
                              item.rect.right, item.rect.top,
                              item.rect.left, item.rect.bottom,
                              item.rect.right, item.rect.bottom};
    if (!FPDFAnnot_AppendAttachmentPoints(annot, &quad)) return false;
    return SetRectAppearance(annot, item);
}

// Removes previously added annotations (page, index) pairs, highest
// index first per page so lower indices stay valid. Returns true only
// when every removal succeeded. Caller holds gMutex/ActiveOperation.
bool RollbackExportAnnotations(
        const std::shared_ptr<Session>& session,
        std::vector<std::pair<jint, int>> added) {
    std::sort(added.begin(), added.end(),
              [](const std::pair<jint, int>& a,
                 const std::pair<jint, int>& b) {
                  return a.first != b.first ? a.first < b.first
                                            : a.second > b.second;
              });
    bool ok = true;
    size_t i = 0;
    while (i < added.size()) {
        const jint pageIndex = added[i].first;
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageIndex);
        if (page.page == nullptr) {
            ok = false;
            while (i < added.size() && added[i].first == pageIndex) ++i;
            continue;
        }
        while (i < added.size() && added[i].first == pageIndex) {
            if (!FPDFPage_RemoveAnnot(page.page, added[i].second)) {
                ok = false;
            }
            ++i;
        }
    }
    return ok;
}

struct ExportWriter {
    FPDF_FILEWRITE base;
    int fd = -1;
    int64_t written = 0;
    bool failed = false;
};

// FPDF_SaveAsCopy write callback: sequential write() to the
// destination descriptor; never seeks, never touches the source.
int ExportWriteBlock(FPDF_FILEWRITE* self, const void* data,
                     unsigned long size) {
    auto* writer = reinterpret_cast<ExportWriter*>(self);
    const auto* bytes = static_cast<const uint8_t*>(data);
    unsigned long done = 0;
    while (done < size) {
        const ssize_t result =
                write(writer->fd, bytes + done,
                      static_cast<size_t>(size - done));
        if (result < 0) {
            if (errno == EINTR) continue;
            writer->failed = true;
            return 0;
        }
        if (result == 0) {
            writer->failed = true;
            return 0;
        }
        done += static_cast<unsigned long>(result);
        writer->written += result;
    }
    return 1;
}

// --- Page images / text extraction / copy save ------------------------

// Bounds for the image and text-extraction calls below; native
// re-validates everything regardless of what Kotlin asks for.
constexpr int kMaxPageObjects = 100000;
constexpr int64_t kMaxImagePixels = 64LL * 1024 * 1024;
constexpr int64_t kMaxImageRawBytes = 256LL * 1024 * 1024;
constexpr int64_t kMaxJpegReplaceBytes = 256LL * 1024 * 1024;
constexpr int kMaxExtractChars = 500000;

// Caller must hold gMutex and an ActiveOperation. On failure returns
// false with gLastError classified: kErrInvalidHandle for an
// out-of-range page index, the mapped PDFium error for a load failure.
bool LoadPageChecked(const std::shared_ptr<Session>& session,
                     jint pageIndex, PageGuard& page) {
    if (!PageIndexInBounds(session, pageIndex)) {
        gLastError = kErrInvalidHandle;
        return false;
    }
    page.page = FPDF_LoadPage(session->document, pageIndex);
    if (page.page == nullptr) {
        gLastError = LoadPageError();
        return false;
    }
    return true;
}

// Caller must hold gMutex and an ActiveOperation, with |page| loaded.
// Returns the page object at |objectIndex| only when it exists and is
// an image object; otherwise nullptr with gLastError classified
// (kErrInvalidHandle for a bad index or a non-image object). The
// returned object is owned by the page: never destroy it, and do not
// use it after the page closes.
FPDF_PAGEOBJECT LookupImageObject(FPDF_PAGE page, jint objectIndex) {
    const int objectCount = FPDFPage_CountObjects(page);
    if (objectCount < 0) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    if (objectIndex < 0 || objectIndex >= objectCount) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    FPDF_PAGEOBJECT object = FPDFPage_GetObject(page, objectIndex);
    if (object == nullptr) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    if (FPDFPageObj_GetType(object) != kPageObjTypeImage) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    return object;
}

// Filter code of the image's first filter: 0 = no filter, 1 =
// DCTDecode, 2 = FlateDecode, 3 = JPXDecode, 4 = JBIG2Decode, 5 =
// CCITTFaxDecode, 6 = any other (or unreadable) filter. The PDF
// filter abbreviations (/DCT, /Fl, /CCF) map to the same codes as
// their full names. Caller holds gMutex and an ActiveOperation.
jint ImageFilterCode(FPDF_PAGEOBJECT imageObject) {
    if (FPDFImageObj_GetImageFilterCount(imageObject) <= 0) return 0;
    const unsigned long length =
            FPDFImageObj_GetImageFilter(imageObject, 0, nullptr, 0);
    if (length == 0 || length > 256) return 6;
    std::vector<char> buffer(static_cast<size_t>(length), '\0');
    if (FPDFImageObj_GetImageFilter(imageObject, 0, buffer.data(),
                                    length) == 0) {
        return 6;
    }
    buffer.back() = '\0';  // Terminate even if PDFium did not.
    const std::string name(buffer.data());
    if (name == "DCTDecode" || name == "DCT") return 1;
    if (name == "FlateDecode" || name == "Fl") return 2;
    if (name == "JPXDecode") return 3;
    if (name == "JBIG2Decode") return 4;
    if (name == "CCITTFaxDecode" || name == "CCF") return 5;
    return 6;
}

// Copies |values| into a new Java array via the given JNIEnv
// New*Array / Set*ArrayRegion member functions, with the same
// exception handling as the explicit array code above. On success
// gLastError is kErrNone; on failure nullptr is returned with
// gLastError classified.
template <typename Array, typename Elem, typename NewFn, typename SetFn>
Array MakeJavaArray(JNIEnv* env, const std::vector<Elem>& values,
                    NewFn newFn, SetFn setFn) {
    if (values.size() >
        static_cast<size_t>(std::numeric_limits<jsize>::max())) {
        gLastError = kErrTooLarge;
        return nullptr;
    }
    const jsize length = static_cast<jsize>(values.size());
    Array result = (env->*newFn)(length);
    if (result == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    if (length > 0) {
        (env->*setFn)(result, 0, length, values.data());
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(result);
        gLastError = kErrUnknown;
        return nullptr;
    }
    gLastError = kErrNone;
    return result;
}

// --- Text layer -------------------------------------------------------

// Caps mirrored in Kotlin (PdfiumActor.kt); native re-validates all.
constexpr jint kMaxTextLayerItems = 10000;
constexpr jint kMaxTextLayerCharsPerItem = 8192;
constexpr int64_t kMaxTextLayerTotalChars = 1000000;
constexpr int64_t kMaxTextLayerFontBytes = 32LL * 1024 * 1024;
constexpr int64_t kMinTextLayerFontBytes = 12;
constexpr float kMaxTextLayerFontSize = 10000.0f;
constexpr float kMaxTextLayerCoordinate = 1000000.0f;
// Bounds for the horizontal fit scale (box width / natural text
// width) of one item. A required scale outside this range means the
// box/font-size pair is not a plausible OCR line, but that alone
// must not fail (and roll back) the whole batch: the scale is
// clamped to the nearest bound instead of rejecting the item, so
// the text matrix stays bounded and non-degenerate and every other
// item is unaffected. The clamped item simply under- or overfills
// its box width.
constexpr double kMinTextLayerScaleX = 0.01;
constexpr double kMaxTextLayerScaleX = 100.0;

struct TextLayerItem {
    jint pageIndex = 0;
    uint32_t argb = 0;
    uint32_t coverArgb = 0;
    float left = 0;
    float top = 0;
    float right = 0;
    float bottom = 0;
    float fontSize = 0;
    // UTF-16 code units exactly as given, NUL-terminated for SetText.
    std::vector<FPDF_WCHAR> text;
};

struct InsertedTextObject {
    jint pageIndex;
    FPDF_PAGEOBJECT object;
};

// Owns the loaded CID font handle until scope exit. Closing it after
// insertion/generation is safe: the document keeps the embedded font
// resource the text objects reference (verified by save/reopen).
struct FontGuard {
    FPDF_FONT font = nullptr;
    ~FontGuard() {
        if (font != nullptr) FPDFFont_Close(font);
    }
    FontGuard(const FontGuard&) = delete;
    FontGuard& operator=(const FontGuard&) = delete;
    FontGuard() = default;
};

// Owns a created page object until FPDFPage_InsertObject takes it.
struct PageObjectGuard {
    FPDF_PAGEOBJECT obj = nullptr;
    ~PageObjectGuard() {
        if (obj != nullptr) FPDFPageObj_Destroy(obj);
    }
    PageObjectGuard(const PageObjectGuard&) = delete;
    PageObjectGuard& operator=(const PageObjectGuard&) = delete;
    PageObjectGuard() = default;
};

bool SetObjectFillColor(FPDF_PAGEOBJECT object, uint32_t argb) {
    return FPDFPageObj_SetFillColor(object, (argb >> 16) & 0xFFu,
                                    (argb >> 8) & 0xFFu, argb & 0xFFu,
                                    (argb >> 24) & 0xFFu) != 0;
}

// Inserts one item's cover rectangle (when requested) and text
// object into |page|, in that order so the text paints over the
// cover. Every inserted object is appended to |inserted| (whose
// capacity the caller reserved, so appending cannot throw) for
// rollback. On failure the not-yet-inserted object is destroyed by
// its guard and previously inserted objects stay in |inserted| for
// the caller to roll back. Caller holds gMutex/ActiveOperation.
bool InsertTextLayerItem(FPDF_DOCUMENT document, FPDF_FONT font,
                         FPDF_PAGE page, const TextLayerItem& item,
                         std::vector<InsertedTextObject>& inserted) {
    if (item.coverArgb != 0) {
        PageObjectGuard cover;
        cover.obj = FPDFPageObj_CreateNewRect(
                item.left, item.bottom, item.right - item.left,
                item.top - item.bottom);
        if (cover.obj == nullptr ||
            !SetObjectFillColor(cover.obj, item.coverArgb) ||
            !FPDFPath_SetDrawMode(cover.obj, kFillModeAlternate, 0) ||
            !FPDFPage_InsertObject(page, cover.obj)) {
            return false;
        }
        inserted.push_back({item.pageIndex, cover.obj});
        cover.obj = nullptr;  // Owned by the page now.
    }

    PageObjectGuard text;
    text.obj = FPDFPageObj_CreateTextObj(document, font, item.fontSize);
    if (text.obj == nullptr) return false;
    if (!FPDFText_SetText(text.obj, item.text.data())) return false;
    // argb == 0 is the invisible OCR layer (render mode 3); any
    // other value is visible filled text (render mode 0).
    const FPDF_TEXT_RENDERMODE renderMode =
            item.argb == 0 ? FPDF_TEXTRENDERMODE_INVISIBLE
                           : FPDF_TEXTRENDERMODE_FILL;
    if (!FPDFTextObj_SetTextRenderMode(text.obj, renderMode)) return false;
    if (!SetObjectFillColor(text.obj, item.argb)) return false;

    // Fit the box horizontally: measure the natural bounds at the
    // requested font size (baseline at y = 0, left bearing at
    // boundsLeft), then scale x so the rendered width fills the box
    // and translate the left edge to item.left and the baseline to
    // item.bottom. Text whose bounds cannot be measured (e.g.
    // whitespace only) keeps natural width at the box's left edge.
    float boundsLeft = 0, boundsBottom = 0, boundsRight = 0, boundsTop = 0;
    double scaleX = 1.0;
    double translateX = item.left;
    if (FPDFPageObj_GetBounds(text.obj, &boundsLeft, &boundsBottom,
                              &boundsRight, &boundsTop) &&
        std::isfinite(boundsLeft) && std::isfinite(boundsRight) &&
        boundsRight > boundsLeft) {
        scaleX = static_cast<double>(item.right - item.left) /
                 static_cast<double>(boundsRight - boundsLeft);
        // Clamp an out-of-range scale to the nearest bound rather
        // than failing this item (which would roll back the whole
        // batch): one implausible box/font-size pair must not lose
        // every other line. This also maps an overflowed +infinity
        // (near-zero natural width) to kMaxTextLayerScaleX and an
        // underflowed 0 to kMinTextLayerScaleX. NaN cannot arise
        // from the finite, positive widths above; if it ever did,
        // fall back to natural width (scale 1) like unmeasurable
        // bounds instead of writing a NaN matrix.
        if (std::isnan(scaleX)) {
            scaleX = 1.0;
        } else {
            scaleX = std::clamp(scaleX, kMinTextLayerScaleX,
                                kMaxTextLayerScaleX);
        }
        translateX = static_cast<double>(item.left) -
                     scaleX * static_cast<double>(boundsLeft);
    }
    FPDFPageObj_Transform(text.obj, scaleX, 0, 0, 1, translateX,
                          static_cast<double>(item.bottom));
    if (!FPDFPage_InsertObject(page, text.obj)) return false;
    inserted.push_back({item.pageIndex, text.obj});
    text.obj = nullptr;  // Owned by the page now.
    return true;
}

// Removes every object in |inserted| from its page (reverse
// insertion order per page) and destroys it, then regenerates the
// content of pages in |generatedPages| (pages whose content stream
// was already regenerated with the new objects, so removal alone
// would leave the text in the stream). Returns true only when every
// removal, destroy and regeneration succeeded; an object whose
// removal fails is left owned by its page and never destroyed.
// Caller holds gMutex/ActiveOperation.
bool RollbackTextLayer(const std::shared_ptr<Session>& session,
                       std::vector<InsertedTextObject>& inserted,
                       const std::vector<jint>& generatedPages) {
    bool ok = true;
    try {
        std::vector<jint> pages;
        for (const InsertedTextObject& entry : inserted) {
            if (std::find(pages.begin(), pages.end(), entry.pageIndex) ==
                pages.end()) {
                pages.push_back(entry.pageIndex);
            }
        }
        for (jint pageIndex : pages) {
            PageGuard page;
            page.page = FPDF_LoadPage(session->document, pageIndex);
            if (page.page == nullptr) {
                ok = false;
                continue;
            }
            bool pageOk = true;
            for (auto it = inserted.rbegin(); it != inserted.rend(); ++it) {
                if (it->pageIndex != pageIndex) continue;
                if (FPDFPage_RemoveObject(page.page, it->object)) {
                    FPDFPageObj_Destroy(it->object);
                } else {
                    pageOk = false;
                    ok = false;
                }
            }
            if (pageOk &&
                std::find(generatedPages.begin(), generatedPages.end(),
                          pageIndex) != generatedPages.end() &&
                !FPDFPage_GenerateContent(page.page)) {
                ok = false;
            }
        }
    } catch (const std::bad_alloc&) {
        ok = false;
    } catch (const std::length_error&) {
        ok = false;
    }
    inserted.clear();
    return ok;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeInitLibrary(
        JNIEnv*, jobject) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    if (!gLibraryInitialized) {
        FPDF_InitLibrary();
        gLibraryInitialized = true;
    }
    ++gInitRefCount;
    gLastError = kErrNone;
    return kErrNone;
}

JNIEXPORT void JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeReleaseLibrary(
        JNIEnv*, jobject) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    if (gInitRefCount <= 0) return;
    --gInitRefCount;
    MaybeDestroyLibraryLocked();
}

JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeLastError(
        JNIEnv*, jobject) {
    return gLastError;
}

// Returns an opaque session token (>0) or 0 on failure; nativeLastError()
// then carries the classified reason. The descriptor is dup()ed; the caller
// keeps ownership of the original. The whole load-and-register sequence
// holds gMutex, so library release/destroy and close cannot interleave
// with an in-flight open.
JNIEXPORT jlong JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeOpenDocument(
        JNIEnv* env, jobject, jint fd, jlong fileSize, jbyteArray password) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    gLastError = kErrNone;
    if (gInitRefCount <= 0) {
        gLastError = kErrInvalidHandle;
        return 0;
    }
    if (fd < 0 || fileSize <= 0) {
        gLastError = kErrFile;
        return 0;
    }
    // FPDF_FILEACCESS.m_FileLen is unsigned long: 32-bit on 32-bit ABIs.
    if (static_cast<uint64_t>(fileSize) >
        static_cast<uint64_t>(static_cast<unsigned long>(-1))) {
        gLastError = kErrTooLarge;
        return 0;
    }
    if (gNextToken <= 0 ||
        gNextToken == std::numeric_limits<jlong>::max()) {
        // Token space exhausted; refuse before signed overflow and never
        // reuse a token.
        gLastError = kErrUnknown;
        return 0;
    }

    const int dupFd = dup(fd);
    if (dupFd < 0) {
        gLastError = kErrIo;
        return 0;
    }

    std::string passwordStr;
    if (password != nullptr) {
        const jsize len = env->GetArrayLength(password);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            close(dupFd);
            gLastError = kErrUnknown;
            return 0;
        }
        if (len > 0) {
            try {
                passwordStr.resize(static_cast<size_t>(len));
            } catch (const std::bad_alloc&) {
                close(dupFd);
                gLastError = kErrUnknown;
                return 0;
            } catch (const std::length_error&) {
                close(dupFd);
                gLastError = kErrUnknown;
                return 0;
            }
            env->GetByteArrayRegion(
                    password, 0, len,
                    reinterpret_cast<jbyte*>(passwordStr.data()));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                WipePassword(passwordStr);
                close(dupFd);
                gLastError = kErrUnknown;
                return 0;
            }
        }
    }

    // make_shared in try/catch: a control-block allocation failure cannot
    // leak a raw Session or the duplicated descriptor.
    std::shared_ptr<Session> session;
    try {
        session = std::make_shared<Session>();
    } catch (const std::bad_alloc&) {
        WipePassword(passwordStr);
        close(dupFd);
        gLastError = kErrUnknown;
        return 0;
    }
    session->fd = dupFd;
    session->fileSize = fileSize;
    session->fileAccess.m_FileLen = static_cast<unsigned long>(fileSize);
    session->fileAccess.m_GetBlock = &GetBlock;
    session->fileAccess.m_Param = session.get();

    ++gActiveOperations;
    FPDF_DOCUMENT document = FPDF_LoadCustomDocument(
            &session->fileAccess,
            passwordStr.empty() ? nullptr : passwordStr.c_str());
    const unsigned long loadError =
            document == nullptr ? FPDF_GetLastError() : FPDF_ERR_SUCCESS;
    --gActiveOperations;
    // Wipe our copy of the password regardless of outcome.
    WipePassword(passwordStr);

    if (document == nullptr) {
        gLastError = MapPdfiumError(loadError);
        close(dupFd);
        session->fd = -1;
        return 0;
    }

    session->document = document;
    const jlong token = gNextToken++;
    try {
        gSessions[token] = session;
    } catch (const std::bad_alloc&) {
        FPDF_CloseDocument(document);
        session->document = nullptr;
        close(dupFd);
        session->fd = -1;
        gLastError = kErrUnknown;
        return 0;
    }
    return token;
}

JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativePageCount(
        JNIEnv*, jobject, jlong token) {
    // Lookup, state check and the FPDF call are one critical section, and
    // the shared_ptr keeps the Session alive for the whole call: a
    // concurrent close either runs entirely before (invalid handle) or
    // waits until this count finishes. No freed pointer is ever touched.
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    ++gActiveOperations;
    const int count = FPDF_GetPageCount(session->document);
    --gActiveOperations;
    gLastError = kErrNone;
    return count;
}

// Returns [widthPoints, heightPoints] for the page, or nullptr with
// nativeLastError() set. Lookup, bounds check, page load and size read are
// one critical section under gMutex, as in nativePageCount.
JNIEXPORT jfloatArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativePageSize(
        JNIEnv* env, jobject, jlong token, jint pageIndex) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }

    jfloat size[2];
    {
        ActiveOperation operation;
        if (!PageIndexInBounds(session, pageIndex)) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageIndex);
        if (page.page == nullptr) {
            gLastError = LoadPageError();
            return nullptr;
        }
        size[0] = FPDF_GetPageWidthF(page.page);
        size[1] = FPDF_GetPageHeightF(page.page);
    }  // Page closed, operation released; gMutex still held.

    if (!std::isfinite(size[0]) || !std::isfinite(size[1]) ||
        size[0] <= 0 || size[1] <= 0) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    jfloatArray result = env->NewFloatArray(2);
    if (result == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    env->SetFloatArrayRegion(result, 0, 2, size);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(result);
        gLastError = kErrUnknown;
        return nullptr;
    }
    gLastError = kErrNone;
    return result;
}

// Renders the page into a width x height bitmap over an opaque white
// background and returns row-major ARGB pixels (width * height entries),
// or nullptr with nativeLastError() set. The whole sequence holds gMutex;
// the guards destroy the bitmap, close the page and release the active
// operation on every exit path, in that order.
JNIEXPORT jintArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeRenderPage(
        JNIEnv* env, jobject, jlong token, jint pageIndex, jint width,
        jint height) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    if (width < 1 || height < 1) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    const int64_t pixelCount =
            static_cast<int64_t>(width) * static_cast<int64_t>(height);
    if (width > kMaxRenderDimension || height > kMaxRenderDimension ||
        pixelCount > kMaxRenderPixels) {
        gLastError = kErrTooLarge;
        return nullptr;
    }

    std::vector<jint> pixels;
    {
        ActiveOperation operation;
        if (!PageIndexInBounds(session, pageIndex)) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageIndex);
        if (page.page == nullptr) {
            gLastError = LoadPageError();
            return nullptr;
        }
        BitmapGuard bitmap;
        bitmap.bitmap = FPDFBitmap_Create(width, height, 1);
        if (bitmap.bitmap == nullptr) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        if (!FPDFBitmap_FillRect(bitmap.bitmap, 0, 0, width, height,
                                 0xFFFFFFFFu)) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        FPDF_RenderPageBitmap(bitmap.bitmap, page.page, 0, 0, width, height,
                              0, FPDF_ANNOT | FPDF_LCD_TEXT);

        // FPDFBitmap_Create with alpha=1 yields BGRA bytes per pixel.
        const auto* buffer = static_cast<const uint8_t*>(
                FPDFBitmap_GetBuffer(bitmap.bitmap));
        const int stride = FPDFBitmap_GetStride(bitmap.bitmap);
        if (buffer == nullptr || stride < width * 4) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        try {
            pixels.resize(static_cast<size_t>(pixelCount));
        } catch (const std::bad_alloc&) {
            gLastError = kErrUnknown;
            return nullptr;
        } catch (const std::length_error&) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        for (jint y = 0; y < height; ++y) {
            const uint8_t* row =
                    buffer + static_cast<size_t>(y) *
                                     static_cast<size_t>(stride);
            jint* out = pixels.data() +
                        static_cast<size_t>(y) *
                                static_cast<size_t>(width);
            for (jint x = 0; x < width; ++x) {
                const uint8_t* px = row + static_cast<size_t>(x) * 4;
                const uint32_t argb =
                        (static_cast<uint32_t>(px[3]) << 24) |
                        (static_cast<uint32_t>(px[2]) << 16) |
                        (static_cast<uint32_t>(px[1]) << 8) |
                        static_cast<uint32_t>(px[0]);
                out[x] = static_cast<jint>(argb);
            }
        }
    }  // Bitmap destroyed, page closed, operation released; lock held.

    jintArray result = env->NewIntArray(static_cast<jsize>(pixelCount));
    if (result == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    env->SetIntArrayRegion(result, 0, static_cast<jsize>(pixelCount),
                           pixels.data());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(result);
        gLastError = kErrUnknown;
        return nullptr;
    }
    gLastError = kErrNone;
    return result;
}

// Searches one page for queryUtf16 and returns the match rectangles, or
// nullptr with nativeLastError() set. A page with no matches is NOT an
// error: it returns the two-element array [0, 0].
//
// Query: raw UTF-16 code units (Kotlin CharArray), passed to PDFium
// unchanged apart from a terminating NUL, so Arabic text and surrogate
// pairs survive exactly. Matching is PDFium's code-unit matching: no
// Unicode normalization, diacritic folding or bidi reordering is applied,
// so a PDF storing Arabic in visual order or presentation forms may not
// match a logical-order query. Empty queries, embedded NULs and queries
// longer than kMaxSearchQueryChars are rejected. flags uses the
// fpdf_text.h values (1 = match case, 2 = whole word, 4 = consecutive);
// unknown bits are masked off.
//
// Result layout (FloatArray; counts are exact integers in float form):
//   [0] matchCount
//   [1] truncated: 1 if any bound below cut results, else 0
//   then per match: rectCount, followed by rectCount rectangles of
//   (left, top, right, bottom).
// Rectangles are in PDF page points (1/72 inch) in PDF user space:
// origin at the page's bottom-left, y growing upwards, so top >= bottom
// for ordinary text. To draw over a top-left-origin rendering of height
// pageHeightPoints, use x = left, y = pageHeightPoints - top,
// width = right - left, height = top - bottom (all scaled by
// renderedWidthPx / pageWidthPoints). A match with no readable
// rectangles is skipped (never emitted with rectCount 0, which the
// Kotlin parser also skips defensively) and sets truncated, since a
// real match was omitted; it must not fail the whole page search.
//
// Bounds: at most kMaxSearchMatches matches, kMaxSearchRectsPerMatch
// rectangles per match and kMaxSearchRectsTotal overall; hitting any of
// them sets truncated and stops (or, per match, caps that match and
// continues). The whole sequence holds gMutex like every other call, and
// the guards close the search handle, text page and page on every path.
JNIEXPORT jfloatArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeSearchPage(
        JNIEnv* env, jobject, jlong token, jint pageIndex,
        jcharArray queryUtf16, jint flags) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    if (queryUtf16 == nullptr) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    const jsize queryLen = env->GetArrayLength(queryUtf16);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    if (queryLen < 1 || queryLen > kMaxSearchQueryChars) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    // jchar and FPDF_WCHAR are both unsigned 16-bit UTF-16 code units.
    std::vector<FPDF_WCHAR> query;
    try {
        query.resize(static_cast<size_t>(queryLen) + 1, 0);
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }
    env->GetCharArrayRegion(queryUtf16, 0, queryLen,
                            reinterpret_cast<jchar*>(query.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    for (jsize i = 0; i < queryLen; ++i) {
        if (query[static_cast<size_t>(i)] == 0) {
            // An embedded NUL would silently shorten the search.
            gLastError = kErrUnknown;
            return nullptr;
        }
    }
    const unsigned long searchFlags =
            static_cast<unsigned long>(flags) & kSearchKnownFlags;

    std::vector<jfloat> out;
    try {
        out.push_back(0);  // [0] matchCount, filled in below.
        out.push_back(0);  // [1] truncated flag, filled in below.
        ActiveOperation operation;
        if (!PageIndexInBounds(session, pageIndex)) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageIndex);
        if (page.page == nullptr) {
            gLastError = LoadPageError();
            return nullptr;
        }
        TextPageGuard textPage;
        textPage.textPage = FPDFText_LoadPage(page.page);
        if (textPage.textPage == nullptr) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        SearchGuard search;
        search.search = FPDFText_FindStart(textPage.textPage, query.data(),
                                           searchFlags, 0);
        if (search.search == nullptr) {
            gLastError = kErrUnknown;
            return nullptr;
        }

        int matchCount = 0;
        int totalRects = 0;
        bool truncated = false;
        while (FPDFText_FindNext(search.search)) {
            if (matchCount >= kMaxSearchMatches) {
                truncated = true;
                break;
            }
            const int startIndex = FPDFText_GetSchResultIndex(search.search);
            const int charCount = FPDFText_GetSchCount(search.search);
            int rectCount = 0;
            if (startIndex >= 0 && charCount > 0) {
                rectCount = FPDFText_CountRects(textPage.textPage, startIndex,
                                                charCount);
                if (rectCount < 0) rectCount = 0;
            }
            if (rectCount > kMaxSearchRectsPerMatch) {
                rectCount = kMaxSearchRectsPerMatch;
                truncated = true;
            }
            bool totalCapHit = false;
            if (rectCount > kMaxSearchRectsTotal - totalRects) {
                rectCount = kMaxSearchRectsTotal - totalRects;
                truncated = true;
                totalCapHit = true;
            }
            // Collect first, emit second: rectCount in the result is the
            // number actually emitted, so a failed/non-finite GetRect can
            // never desynchronise the Kotlin parser.
            std::vector<jfloat> rects;
            rects.reserve(static_cast<size_t>(rectCount) * 4);
            for (int r = 0; r < rectCount; ++r) {
                double left = 0, top = 0, right = 0, bottom = 0;
                if (!FPDFText_GetRect(textPage.textPage, r, &left, &top,
                                      &right, &bottom) ||
                    !std::isfinite(left) || !std::isfinite(top) ||
                    !std::isfinite(right) || !std::isfinite(bottom)) {
                    continue;
                }
                rects.push_back(static_cast<jfloat>(left));
                rects.push_back(static_cast<jfloat>(top));
                rects.push_back(static_cast<jfloat>(right));
                rects.push_back(static_cast<jfloat>(bottom));
            }
            const int emitted = static_cast<int>(rects.size() / 4);
            if (emitted < rectCount) truncated = true;
            if (emitted == 0) {
                // No highlight geometry for this match: skip it instead
                // of emitting a rectCount-0 match or failing the page.
                // It does not consume the match cap, but the omission
                // means the result is incomplete.
                truncated = true;
                if (totalCapHit) break;
                continue;
            }
            out.push_back(static_cast<jfloat>(emitted));
            out.insert(out.end(), rects.begin(), rects.end());
            totalRects += emitted;
            ++matchCount;
            if (totalCapHit) break;
        }
        out[0] = static_cast<jfloat>(matchCount);
        out[1] = truncated ? 1.0f : 0.0f;
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }  // Guards closed search/text page/page; gMutex still held.

    jfloatArray result = env->NewFloatArray(static_cast<jsize>(out.size()));
    if (result == nullptr || env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return nullptr;
    }
    env->SetFloatArrayRegion(result, 0, static_cast<jsize>(out.size()),
                             out.data());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(result);
        gLastError = kErrUnknown;
        return nullptr;
    }
    gLastError = kErrNone;
    return result;
}

// Exports a copy of the document with the encoded vector annotations
// embedded as real PDF annotations, written to destinationFd, and
// returns bytes written (> 0) or -1 with nativeLastError() set.
//
// The source file is never written: annotations are added to the
// in-memory document, FPDF_SaveAsCopy (full rewrite, security kept)
// streams the copy to the destination, and the added annotations are
// then removed again, on success and on failure, so the live session
// does not keep them and repeated exports do not duplicate them. If
// that rollback itself fails the export reports an error even when
// the file was written. The destination must be a writable regular
// file and not the source file (same device+inode is rejected); it
// is truncated only after every annotation was added successfully,
// and on a later failure it may be empty or partially written.
//
// Wire format: see encodePdfiumExportAnnotations in Kotlin. Every
// value is re-validated here before the document is touched.
JNIEXPORT jlong JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeExportAnnotatedCopy(
        JNIEnv* env, jobject, jlong token, jint destinationFd,
        jintArray wireInts, jfloatArray wireFloats) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    if (destinationFd < 0 || wireInts == nullptr || wireFloats == nullptr) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    const jsize intsLength = env->GetArrayLength(wireInts);
    const jsize floatsLength = env->GetArrayLength(wireFloats);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }
    std::vector<jint> ints;
    std::vector<jfloat> floats;
    try {
        ints.resize(static_cast<size_t>(intsLength));
        floats.resize(static_cast<size_t>(floatsLength));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }
    if (intsLength > 0) {
        env->GetIntArrayRegion(wireInts, 0, intsLength, ints.data());
    }
    if (floatsLength > 0) {
        env->GetFloatArrayRegion(wireFloats, 0, floatsLength, floats.data());
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }

    // Parse and validate the whole wire payload first.
    std::vector<ExportAnnotation> items;
    bool valid = intsLength >= 1;
    jint count = valid ? ints[0] : -1;
    if (count < 0 || count > kMaxExportAnnotations ||
        intsLength != 1 + count * 6) {
        valid = false;
    }
    size_t floatOffset = 0;
    int64_t totalPoints = 0;
    if (valid) {
        try {
            items.reserve(static_cast<size_t>(count));
            for (jint n = 0; n < count && valid; ++n) {
                const jint* head = &ints[1 + n * 6];
                ExportAnnotation item;
                item.kind = head[0];
                item.pageIndex = head[1];
                item.argb = static_cast<uint32_t>(head[2]);
                item.fillArgb = static_cast<uint32_t>(head[3]);
                item.hasFill = head[4] != 0;
                const jint pointCount = head[5];
                if (item.pageIndex < 0 || head[4] < 0 || head[4] > 1 ||
                    floatOffset >= floats.size()) {
                    valid = false;
                    break;
                }
                item.strokeWidth = floats[floatOffset++];
                if (item.kind == kExportKindInk) {
                    if (item.hasFill || pointCount < 1 ||
                        pointCount > kMaxExportPointsPerInk ||
                        !std::isfinite(item.strokeWidth) ||
                        item.strokeWidth <= 0 ||
                        item.strokeWidth > kMaxExportStrokeWidth ||
                        floats.size() - floatOffset <
                                static_cast<size_t>(pointCount) * 2) {
                        valid = false;
                        break;
                    }
                    totalPoints += pointCount;
                    if (totalPoints > kMaxExportTotalPoints) {
                        valid = false;
                        break;
                    }
                    item.points.reserve(static_cast<size_t>(pointCount));
                    for (jint p = 0; p < pointCount; ++p) {
                        const float x = floats[floatOffset++];
                        const float y = floats[floatOffset++];
                        if (!std::isfinite(x) || !std::isfinite(y)) {
                            valid = false;
                            break;
                        }
                        item.points.push_back(FS_POINTF{x, y});
                    }
                } else if (item.kind == kExportKindRectangle ||
                           item.kind == kExportKindHighlight) {
                    if (pointCount != 0 ||
                        floats.size() - floatOffset < 4) {
                        valid = false;
                        break;
                    }
                    item.rect.left = floats[floatOffset++];
                    item.rect.top = floats[floatOffset++];
                    item.rect.right = floats[floatOffset++];
                    item.rect.bottom = floats[floatOffset++];
                    if (!std::isfinite(item.rect.left) ||
                        !std::isfinite(item.rect.top) ||
                        !std::isfinite(item.rect.right) ||
                        !std::isfinite(item.rect.bottom) ||
                        item.rect.left >= item.rect.right ||
                        item.rect.bottom >= item.rect.top) {
                        valid = false;
                        break;
                    }
                    if (item.kind == kExportKindRectangle) {
                        if (!std::isfinite(item.strokeWidth) ||
                            item.strokeWidth <= 0 ||
                            item.strokeWidth > kMaxExportStrokeWidth) {
                            valid = false;
                            break;
                        }
                    } else if (item.hasFill || item.strokeWidth != 0) {
                        valid = false;
                        break;
                    }
                } else {
                    valid = false;
                    break;
                }
                items.push_back(std::move(item));
            }
        } catch (const std::bad_alloc&) {
            gLastError = kErrUnknown;
            return -1;
        } catch (const std::length_error&) {
            gLastError = kErrUnknown;
            return -1;
        }
    }
    if (!valid || floatOffset != floats.size()) {
        gLastError = kErrInvalidHandle;
        return -1;
    }

    // Destination must be a regular file and not the source file.
    struct stat destinationStat {};
    struct stat sourceStat {};
    if (fstat(destinationFd, &destinationStat) != 0 ||
        !S_ISREG(destinationStat.st_mode)) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    if (session->fd >= 0 && fstat(session->fd, &sourceStat) == 0 &&
        sourceStat.st_dev == destinationStat.st_dev &&
        sourceStat.st_ino == destinationStat.st_ino) {
        gLastError = kErrInvalidHandle;
        return -1;
    }

    ActiveOperation operation;
    for (const ExportAnnotation& item : items) {
        if (!PageIndexInBounds(session, item.pageIndex)) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
    }

    // Add annotations grouped by page (input order kept within a
    // page), recording each index for rollback.
    std::vector<size_t> order(items.size());
    for (size_t i = 0; i < items.size(); ++i) order[i] = i;
    std::stable_sort(order.begin(), order.end(),
                     [&items](size_t a, size_t b) {
                         return items[a].pageIndex < items[b].pageIndex;
                     });
    std::vector<std::pair<jint, int>> added;
    bool addOk = true;
    size_t cursor = 0;
    while (cursor < order.size() && addOk) {
        const jint pageIndex = items[order[cursor]].pageIndex;
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageIndex);
        if (page.page == nullptr) {
            addOk = false;
            break;
        }
        while (cursor < order.size() &&
               items[order[cursor]].pageIndex == pageIndex) {
            int annotIndex = -1;
            const bool ok = AddExportAnnotation(
                    page.page, items[order[cursor]], &annotIndex);
            if (annotIndex >= 0) {
                added.emplace_back(pageIndex, annotIndex);
            }
            if (!ok) {
                addOk = false;
                break;
            }
            ++cursor;
        }
    }

    jint error = kErrNone;
    int64_t written = 0;
    if (!addOk) {
        error = kErrUnknown;
    } else if (ftruncate(destinationFd, 0) != 0 ||
               lseek(destinationFd, 0, SEEK_SET) < 0) {
        error = kErrIo;
    } else {
        ExportWriter writer;
        writer.base.version = 1;
        writer.base.WriteBlock = &ExportWriteBlock;
        writer.fd = destinationFd;
        const FPDF_BOOL saved = FPDF_SaveAsCopy(
                session->document, &writer.base, kSaveNoIncremental);
        written = writer.written;
        if (!saved || writer.failed || written <= 0) {
            error = writer.failed ? kErrIo : kErrUnknown;
        }
    }

    // Always restore the live document, success or failure.
    if (!RollbackExportAnnotations(session, added) && error == kErrNone) {
        error = kErrUnknown;
    }
    if (error != kErrNone) {
        gLastError = error;
        return -1;
    }
    gLastError = kErrNone;
    return static_cast<jlong>(written);
}


// Builds a NEW document from planned pages of one or more open source
// sessions and saves it to destinationFd. Pages move via
// FPDF_ImportPagesByIndex (real import: text, links, annotations and
// quality survive; nothing is re-rendered), grouped into runs of
// consecutive same-source pages for efficiency; rotation deltas are
// then added to each output page's existing /Rotate. Sources are only
// read. The destination must be a writable regular file and must not
// be any source file (same device+inode rejected); it is truncated
// only once the built document is ready to save, so an abort/failure
// before saving leaves its previous contents untouched (callers still
// delete it on failure). Progress callback (nullable) runs on this
// thread after each imported run; returning false aborts before
// saving and returns -2. Other failures return -1 with
// nativeLastError() set. Wire format: see nativeBuildDocument in
// Kotlin; every value is re-validated here.
JNIEXPORT jlong JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeBuildDocument(
        JNIEnv* env, jobject, jlongArray tokens, jintArray wireInts,
        jint destinationFd, jobject progress) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    if (tokens == nullptr || wireInts == nullptr || destinationFd < 0) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    const jsize tokenCount = env->GetArrayLength(tokens);
    const jsize intsLength = env->GetArrayLength(wireInts);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }
    // Wire bound: header + per-source count + 2 ints per page.
    if (tokenCount < 1 || tokenCount > 512 || intsLength < 2 ||
        intsLength > 2 + 512 + 2 * 100000) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    std::vector<jlong> tokenValues;
    std::vector<jint> ints;
    try {
        tokenValues.resize(static_cast<size_t>(tokenCount));
        ints.resize(static_cast<size_t>(intsLength));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }
    env->GetLongArrayRegion(tokens, 0, tokenCount, tokenValues.data());
    env->GetIntArrayRegion(wireInts, 0, intsLength, ints.data());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }
    struct PlanItem { jint pageIndex; jint rotationDelta; };
    struct PlanSource {
        std::shared_ptr<Session> session;
        std::vector<PlanItem> items;
    };
    std::vector<PlanSource> sources;
    bool valid = ints[0] == tokenCount && ints[1] >= 1 &&
                 ints[1] <= 100000;
    const jint totalPages = valid ? ints[1] : 0;
    size_t offset = 2;
    int64_t counted = 0;
    if (valid) {
        try {
            sources.reserve(static_cast<size_t>(tokenCount));
            for (jsize s = 0; s < tokenCount && valid; ++s) {
                auto session = Lookup(tokenValues[static_cast<size_t>(s)]);
                if (!session || session->document == nullptr ||
                    offset >= ints.size()) {
                    valid = false;
                    break;
                }
                const jint itemCount = ints[offset++];
                if (itemCount < 1 ||
                    ints.size() - offset <
                            static_cast<size_t>(itemCount) * 2) {
                    valid = false;
                    break;
                }
                PlanSource source;
                source.session = session;
                source.items.reserve(static_cast<size_t>(itemCount));
                const int srcPageCount =
                        FPDF_GetPageCount(session->document);
                for (jint i = 0; i < itemCount; ++i) {
                    const jint pageIndex = ints[offset++];
                    const jint rotation = ints[offset++];
                    if (pageIndex < 0 || pageIndex >= srcPageCount ||
                        rotation < 0 || rotation > 3) {
                        valid = false;
                        break;
                    }
                    source.items.push_back(PlanItem{pageIndex, rotation});
                }
                counted += itemCount;
                sources.push_back(std::move(source));
            }
        } catch (const std::bad_alloc&) {
            gLastError = kErrUnknown;
            return -1;
        } catch (const std::length_error&) {
            gLastError = kErrUnknown;
            return -1;
        }
    }
    if (!valid || counted != totalPages || offset != ints.size()) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    struct stat destinationStat {};
    if (fstat(destinationFd, &destinationStat) != 0 ||
        !S_ISREG(destinationStat.st_mode)) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    for (const PlanSource& source : sources) {
        struct stat sourceStat {};
        if (source.session->fd >= 0 &&
            fstat(source.session->fd, &sourceStat) == 0 &&
            sourceStat.st_dev == destinationStat.st_dev &&
            sourceStat.st_ino == destinationStat.st_ino) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
    }

    // Resolve the progress callback once; a broken callback object is
    // treated as "no progress" rather than failing the build, except
    // that an exception from the callback itself aborts (below).
    jmethodID progressMethod = nullptr;
    if (progress != nullptr) {
        jclass cls = env->GetObjectClass(progress);
        if (cls != nullptr) {
            progressMethod =
                    env->GetMethodID(cls, "onProgress", "(II)Z");
            env->DeleteLocalRef(cls);
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (progressMethod == nullptr) progress = nullptr;
    }

    ActiveOperation operation;
    FPDF_DOCUMENT dest = FPDF_CreateNewDocument();
    if (dest == nullptr) {
        gLastError = kErrUnknown;
        return -1;
    }
    struct DestGuard {
        FPDF_DOCUMENT doc;
        ~DestGuard() { if (doc != nullptr) FPDF_CloseDocument(doc); }
    } destGuard{dest};
    // Best-effort viewer preferences from the first source.
    FPDF_CopyViewerPreferences(dest, sources[0].session->document);

    jint error = kErrNone;
    bool aborted = false;
    int donePages = 0;
    int insertPos = 0;
    // Rotation deltas in output order, applied after all imports.
    std::vector<jint> rotations;
    try {
        rotations.reserve(static_cast<size_t>(totalPages));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    }
    for (const PlanSource& source : sources) {
        if (error != kErrNone || aborted) break;
        size_t i = 0;
        while (i < source.items.size()) {
            // One run of consecutive page indices from this source.
            size_t j = i + 1;
            while (j < source.items.size() &&
                   source.items[j].pageIndex ==
                           source.items[j - 1].pageIndex + 1) {
                ++j;
            }
            std::vector<int> indices;
            try {
                indices.reserve(j - i);
            } catch (const std::bad_alloc&) {
                error = kErrUnknown;
                break;
            }
            for (size_t k = i; k < j; ++k) {
                indices.push_back(source.items[k].pageIndex);
                rotations.push_back(source.items[k].rotationDelta);
            }
            if (!FPDF_ImportPagesByIndex(
                        dest, source.session->document, indices.data(),
                        static_cast<int>(indices.size()), insertPos)) {
                error = kErrUnknown;
                break;
            }
            insertPos += static_cast<int>(indices.size());
            donePages += static_cast<int>(indices.size());
            i = j;
            if (progress != nullptr) {
                const jboolean cont = env->CallBooleanMethod(
                        progress, progressMethod, donePages, totalPages);
                if (env->ExceptionCheck()) {
                    env->ExceptionClear();
                    aborted = true;
                    break;
                }
                if (cont == JNI_FALSE) {
                    aborted = true;
                    break;
                }
            }
        }
    }
    if (aborted) {
        gLastError = kErrNone;
        return -2;
    }
    if (error == kErrNone &&
        FPDF_GetPageCount(dest) != totalPages) {
        error = kErrUnknown;
    }
    // Apply rotation deltas to output pages only.
    for (int pageIndex = 0;
         error == kErrNone && pageIndex < totalPages; ++pageIndex) {
        const jint delta = rotations[static_cast<size_t>(pageIndex)];
        if (delta == 0) continue;
        PageGuard page;
        page.page = FPDF_LoadPage(dest, pageIndex);
        if (page.page == nullptr) {
            error = kErrUnknown;
            break;
        }
        const int current = FPDFPage_GetRotation(page.page);
        FPDFPage_SetRotation(page.page, (current + delta) % 4);
    }
    int64_t written = 0;
    if (error == kErrNone) {
        if (ftruncate(destinationFd, 0) != 0 ||
            lseek(destinationFd, 0, SEEK_SET) < 0) {
            error = kErrIo;
        } else {
            ExportWriter writer;
            writer.base.version = 1;
            writer.base.WriteBlock = &ExportWriteBlock;
            writer.fd = destinationFd;
            const FPDF_BOOL saved = FPDF_SaveAsCopy(
                    dest, &writer.base, kSaveNoIncremental);
            written = writer.written;
            if (!saved || writer.failed || written <= 0) {
                error = writer.failed ? kErrIo : kErrUnknown;
            }
        }
    }
    if (error != kErrNone) {
        gLastError = error;
        return -1;
    }
    gLastError = kErrNone;
    return static_cast<jlong>(written);
}

// Creates a brand-new PDF with one page per JPEG (scanner output)
// and saves it to destinationFd, returning bytes written (> 0), -1
// with nativeLastError() set, or -2 when the progress callback
// aborted between pages. Each JPEG is embedded exactly as given
// via FPDFImageObj_LoadJpegFileInline, which stores it as a
// DCTDecode stream without decoding or recompressing, so quality
// is the caller's. The destination must be a writable regular
// file; it is truncated only once the built document is ready to
// save, so an abort/failure before saving leaves its previous
// contents untouched (callers still delete it on failure, the
// nativeBuildDocument contract). Session-less: no source document
// is involved, but the library must be initialized (the actor
// holds a lease for the call). Progress callback (nullable) runs
// on this thread after each page; returning false aborts before
// saving. Wire format: see nativeCreatePdfFromJpegs in Kotlin;
// every value is re-validated here, including the declared pixel
// dimensions against each JPEG's own header (metadata), so a
// mismatched declaration fails instead of stretching the image.
JNIEXPORT jlong JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeCreatePdfFromJpegs(
        JNIEnv* env, jobject, jobjectArray jpegs, jintArray wireInts,
        jfloatArray wireFloats, jint destinationFd, jobject progress) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    // Caps mirrored in Kotlin (PdfiumActor.kt); native re-validates.
    constexpr jint kMaxPages = 1000;
    constexpr int64_t kMaxJpegBytesPerPage = 64LL * 1024 * 1024;
    constexpr int64_t kMaxTotalJpegBytes = 256LL * 1024 * 1024;
    constexpr jint kMaxDimensionPx = 50000;
    constexpr int64_t kMaxPixelsPerPage = 100000000LL;
    constexpr double kMaxPagePoints = 14400.0;
    if (gInitRefCount <= 0 || jpegs == nullptr || wireInts == nullptr ||
        wireFloats == nullptr || destinationFd < 0) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    const jsize jpegCount = env->GetArrayLength(jpegs);
    const jsize intsLength = env->GetArrayLength(wireInts);
    const jsize floatsLength = env->GetArrayLength(wireFloats);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }
    if (jpegCount < 1 || jpegCount > kMaxPages ||
        intsLength != 1 + jpegCount * 3 ||
        floatsLength != jpegCount * 6) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    std::vector<jint> ints;
    std::vector<jfloat> floats;
    try {
        ints.resize(static_cast<size_t>(intsLength));
        floats.resize(static_cast<size_t>(floatsLength));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }
    env->GetIntArrayRegion(wireInts, 0, intsLength, ints.data());
    env->GetFloatArrayRegion(wireFloats, 0, floatsLength, floats.data());
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return -1;
    }
    struct JpegPagePlan {
        jint jpegBytes;
        jint widthPx;
        jint heightPx;
        double pageWidth;
        double pageHeight;
        double imageX;
        double imageY;
        double imageWidth;
        double imageHeight;
    };
    std::vector<JpegPagePlan> plans;
    try {
        plans.reserve(static_cast<size_t>(jpegCount));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }
    bool valid = ints[0] == jpegCount;
    int64_t totalJpegBytes = 0;
    for (jsize i = 0; valid && i < jpegCount; ++i) {
        JpegPagePlan plan;
        plan.jpegBytes = ints[1 + i * 3];
        plan.widthPx = ints[2 + i * 3];
        plan.heightPx = ints[3 + i * 3];
        plan.pageWidth = floats[i * 6];
        plan.pageHeight = floats[i * 6 + 1];
        plan.imageX = floats[i * 6 + 2];
        plan.imageY = floats[i * 6 + 3];
        plan.imageWidth = floats[i * 6 + 4];
        plan.imageHeight = floats[i * 6 + 5];
        totalJpegBytes += plan.jpegBytes;
        // Geometry: finite, page sides within the PDF points
        // limit, image strictly positive and fully inside the page
        // (1e-3 pt slack for the Float rounding of an exact fit).
        valid = plan.jpegBytes >= 4 &&
                plan.jpegBytes <= kMaxJpegBytesPerPage &&
                totalJpegBytes <= kMaxTotalJpegBytes &&
                plan.widthPx >= 1 && plan.widthPx <= kMaxDimensionPx &&
                plan.heightPx >= 1 && plan.heightPx <= kMaxDimensionPx &&
                static_cast<int64_t>(plan.widthPx) * plan.heightPx <=
                        kMaxPixelsPerPage &&
                std::isfinite(plan.pageWidth) &&
                std::isfinite(plan.pageHeight) &&
                std::isfinite(plan.imageX) &&
                std::isfinite(plan.imageY) &&
                std::isfinite(plan.imageWidth) &&
                std::isfinite(plan.imageHeight) &&
                plan.pageWidth >= 1.0 &&
                plan.pageWidth <= kMaxPagePoints &&
                plan.pageHeight >= 1.0 &&
                plan.pageHeight <= kMaxPagePoints &&
                plan.imageX >= 0.0 && plan.imageY >= 0.0 &&
                plan.imageWidth > 0.0 && plan.imageHeight > 0.0 &&
                plan.imageX + plan.imageWidth <=
                        plan.pageWidth + 1e-3 &&
                plan.imageY + plan.imageHeight <=
                        plan.pageHeight + 1e-3;
        if (valid) plans.push_back(plan);
    }
    if (!valid) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    struct stat destinationStat {};
    if (fstat(destinationFd, &destinationStat) != 0 ||
        !S_ISREG(destinationStat.st_mode)) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    // Resolve the progress callback once, exactly like
    // nativeBuildDocument: a broken callback object means "no
    // progress", an exception from the callback itself aborts.
    jmethodID progressMethod = nullptr;
    if (progress != nullptr) {
        jclass cls = env->GetObjectClass(progress);
        if (cls != nullptr) {
            progressMethod =
                    env->GetMethodID(cls, "onProgress", "(II)Z");
            env->DeleteLocalRef(cls);
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (progressMethod == nullptr) progress = nullptr;
    }

    ActiveOperation operation;
    FPDF_DOCUMENT dest = FPDF_CreateNewDocument();
    if (dest == nullptr) {
        gLastError = kErrUnknown;
        return -1;
    }
    struct DestGuard {
        FPDF_DOCUMENT doc;
        ~DestGuard() { if (doc != nullptr) FPDF_CloseDocument(doc); }
    } destGuard{dest};

    jint error = kErrNone;
    bool aborted = false;
    for (jsize i = 0; i < jpegCount; ++i) {
        const JpegPagePlan& plan = plans[static_cast<size_t>(i)];
        // Copy this page's JPEG out of the Java array; the array is
        // never retained and only one copy is alive at a time.
        auto* jpegArray = static_cast<jbyteArray>(
                env->GetObjectArrayElement(jpegs, i));
        if (jpegArray == nullptr || env->ExceptionCheck()) {
            env->ExceptionClear();
            error = kErrUnknown;
            break;
        }
        const jsize jpegLength = env->GetArrayLength(jpegArray);
        if (env->ExceptionCheck() || jpegLength != plan.jpegBytes) {
            env->ExceptionClear();
            env->DeleteLocalRef(jpegArray);
            error = kErrInvalidHandle;
            break;
        }
        std::vector<uint8_t> jpeg;
        try {
            jpeg.resize(static_cast<size_t>(jpegLength));
        } catch (const std::bad_alloc&) {
            env->DeleteLocalRef(jpegArray);
            error = kErrUnknown;
            break;
        } catch (const std::length_error&) {
            env->DeleteLocalRef(jpegArray);
            error = kErrUnknown;
            break;
        }
        env->GetByteArrayRegion(
                jpegArray, 0, jpegLength,
                reinterpret_cast<jbyte*>(jpeg.data()));
        env->DeleteLocalRef(jpegArray);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            error = kErrUnknown;
            break;
        }
        if (jpeg.size() < 2 || jpeg[0] != 0xFF || jpeg[1] != 0xD8) {
            error = kErrFormat;
            break;
        }
        PageGuard page;
        page.page = FPDFPage_New(dest, static_cast<int>(i),
                                 plan.pageWidth, plan.pageHeight);
        if (page.page == nullptr) {
            error = kErrUnknown;
            break;
        }
        PageObjectGuard image;
        image.obj = FPDFPageObj_NewImageObj(dest);
        if (image.obj == nullptr) {
            error = kErrUnknown;
            break;
        }
        FPDF_PAGE pages[1] = {page.page};
        MemoryFileAccess jpegAccess;
        InitMemoryFileAccess(jpegAccess, jpeg.data(), jpeg.size());
        if (!FPDFImageObj_LoadJpegFileInline(pages, 1, image.obj,
                                             &jpegAccess.base)) {
            error = kErrFormat;
            break;
        }
        // The declared dimensions drive the placement geometry, so
        // they must be the JPEG's real dimensions: a mismatch is a
        // corrupt/misdeclared page, never a silent stretch.
        FPDF_IMAGEOBJ_METADATA metadata{};
        if (!FPDFImageObj_GetImageMetadata(image.obj, page.page,
                                           &metadata) ||
            metadata.width != static_cast<unsigned int>(plan.widthPx) ||
            metadata.height !=
                    static_cast<unsigned int>(plan.heightPx)) {
            error = kErrFormat;
            break;
        }
        if (!FPDFPage_InsertObject(page.page, image.obj)) {
            error = kErrUnknown;
            break;
        }
        FPDF_PAGEOBJECT insertedImage = image.obj;
        image.obj = nullptr;  // Owned by the page now.
        // Map the image unit square onto its page rectangle. This
        // must run after insertion: on a not-yet-inserted image
        // object FPDFPageObj_SetMatrix returns false in the pinned
        // library (verified on the host). The image data's first
        // row is the top row, which PDF image space places at the
        // top of the rectangle, so a plain positive-height matrix
        // displays the JPEG upright.
        const FS_MATRIX imageMatrix{
                static_cast<float>(plan.imageWidth), 0.0f, 0.0f,
                static_cast<float>(plan.imageHeight),
                static_cast<float>(plan.imageX),
                static_cast<float>(plan.imageY)};
        if (!FPDFPageObj_SetMatrix(insertedImage, &imageMatrix)) {
            error = kErrUnknown;
            break;
        }
        if (!FPDFPage_GenerateContent(page.page)) {
            error = kErrUnknown;
            break;
        }
        FPDF_ClosePage(page.page);
        page.page = nullptr;
        if (progress != nullptr) {
            const jboolean cont = env->CallBooleanMethod(
                    progress, progressMethod, static_cast<jint>(i + 1),
                    static_cast<jint>(jpegCount));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                aborted = true;
                break;
            }
            if (cont == JNI_FALSE) {
                aborted = true;
                break;
            }
        }
    }
    if (aborted) {
        gLastError = kErrNone;
        return -2;
    }
    if (error == kErrNone && FPDF_GetPageCount(dest) != jpegCount) {
        error = kErrUnknown;
    }
    int64_t written = 0;
    if (error == kErrNone) {
        if (ftruncate(destinationFd, 0) != 0 ||
            lseek(destinationFd, 0, SEEK_SET) < 0) {
            error = kErrIo;
        } else {
            ExportWriter writer;
            writer.base.version = 1;
            writer.base.WriteBlock = &ExportWriteBlock;
            writer.fd = destinationFd;
            const FPDF_BOOL saved = FPDF_SaveAsCopy(
                    dest, &writer.base, kSaveNoIncremental);
            written = writer.written;
            if (!saved || writer.failed || written <= 0) {
                error = writer.failed ? kErrIo : kErrUnknown;
            }
        }
    }
    if (error != kErrNone) {
        gLastError = error;
        return -1;
    }
    gLastError = kErrNone;
    return static_cast<jlong>(written);
}

// Lists the image objects on one page, or nullptr with
// nativeLastError() set. A page with no images is NOT an error: it
// returns the one-element array [0]. Non-image objects are skipped.
//
// Result layout (DoubleArray; counts and sizes are exact integers in
// double form): [0] imageCount, then per image 8 values:
//   objectIndex, width, height, rawBytes, filterCode,
//   hasTransparency (0/1), boundsWidth, boundsHeight.
// width/height are the image's pixel dimensions from its metadata
// (0 when the metadata cannot be read); rawBytes is the size of the
// still-encoded image data (0 when unavailable); filterCode follows
// ImageFilterCode above; boundsWidth/boundsHeight are the absolute
// on-page size in PDF points (0 when the bounds cannot be read).
// Pages with more than kMaxPageObjects objects are rejected with
// kErrTooLarge instead of being scanned without limit.
JNIEXPORT jdoubleArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativePageImages(
        JNIEnv* env, jobject, jlong token, jint pageIndex) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    std::vector<jdouble> out;
    try {
        out.push_back(0);  // [0] imageCount, filled in below.
        ActiveOperation operation;
        PageGuard page;
        if (!LoadPageChecked(session, pageIndex, page)) return nullptr;
        const int objectCount = FPDFPage_CountObjects(page.page);
        if (objectCount < 0) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        if (objectCount > kMaxPageObjects) {
            gLastError = kErrTooLarge;
            return nullptr;
        }
        int imageCount = 0;
        for (int i = 0; i < objectCount; ++i) {
            FPDF_PAGEOBJECT object = FPDFPage_GetObject(page.page, i);
            if (object == nullptr ||
                FPDFPageObj_GetType(object) != kPageObjTypeImage) {
                continue;
            }
            FPDF_IMAGEOBJ_METADATA metadata{};
            const bool haveMetadata = FPDFImageObj_GetImageMetadata(
                                              object, page.page,
                                              &metadata) != 0;
            const int rawBytes =
                    FPDFImageObj_GetImageDataRaw(object, nullptr, 0);
            float left = 0, bottom = 0, right = 0, top = 0;
            const bool haveBounds = FPDFPageObj_GetBounds(
                                            object, &left, &bottom,
                                            &right, &top) != 0 &&
                                    std::isfinite(left) &&
                                    std::isfinite(bottom) &&
                                    std::isfinite(right) &&
                                    std::isfinite(top);
            out.push_back(static_cast<jdouble>(i));
            out.push_back(haveMetadata
                                  ? static_cast<jdouble>(metadata.width)
                                  : 0);
            out.push_back(haveMetadata
                                  ? static_cast<jdouble>(metadata.height)
                                  : 0);
            out.push_back(rawBytes > 0
                                  ? static_cast<jdouble>(rawBytes)
                                  : 0);
            out.push_back(static_cast<jdouble>(ImageFilterCode(object)));
            out.push_back(FPDFPageObj_HasTransparency(object) ? 1 : 0);
            out.push_back(haveBounds
                                  ? static_cast<jdouble>(
                                            std::fabs(right - left))
                                  : 0);
            out.push_back(haveBounds
                                  ? static_cast<jdouble>(
                                            std::fabs(top - bottom))
                                  : 0);
            ++imageCount;
        }
        out[0] = static_cast<jdouble>(imageCount);
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }  // Page closed, operation released; gMutex still held.
    return MakeJavaArray<jdoubleArray>(env, out, &JNIEnv::NewDoubleArray,
                                       &JNIEnv::SetDoubleArrayRegion);
}

// Decodes one image object to ARGB pixels and returns
// [width, height, ARGB...] row-major, or nullptr with
// nativeLastError() set. The bitmap format from FPDFBitmap_GetFormat
// decides the conversion: Gray (1 byte/px), BGR (3), BGRx (4, alpha
// forced opaque), BGRA and BGRA_Premul (4, alpha kept; premultiplied
// colour values are passed through unchanged). Images over
// kMaxImagePixels (64 MP) are rejected with kErrTooLarge before any
// pixel buffer is allocated. The PDFium bitmap is destroyed on every
// path (BitmapGuard), before the Java array is created.
JNIEXPORT jintArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeImagePixels(
        JNIEnv* env, jobject, jlong token, jint pageIndex,
        jint objectIndex) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    std::vector<jint> out;
    try {
        ActiveOperation operation;
        PageGuard page;
        if (!LoadPageChecked(session, pageIndex, page)) return nullptr;
        FPDF_PAGEOBJECT object = LookupImageObject(page.page, objectIndex);
        if (object == nullptr) return nullptr;
        BitmapGuard bitmap;
        bitmap.bitmap = FPDFImageObj_GetBitmap(object);
        if (bitmap.bitmap == nullptr) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        const int width = FPDFBitmap_GetWidth(bitmap.bitmap);
        const int height = FPDFBitmap_GetHeight(bitmap.bitmap);
        if (width < 1 || height < 1) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        const int64_t pixelCount =
                static_cast<int64_t>(width) * static_cast<int64_t>(height);
        if (pixelCount > kMaxImagePixels) {
            gLastError = kErrTooLarge;
            return nullptr;
        }
        int bytesPerPixel = 0;
        switch (FPDFBitmap_GetFormat(bitmap.bitmap)) {
            case FPDFBitmap_Gray: bytesPerPixel = 1; break;
            case FPDFBitmap_BGR: bytesPerPixel = 3; break;
            case FPDFBitmap_BGRx:
            case FPDFBitmap_BGRA:
            case FPDFBitmap_BGRA_Premul: bytesPerPixel = 4; break;
            default:
                gLastError = kErrUnknown;
                return nullptr;
        }
        const int format = FPDFBitmap_GetFormat(bitmap.bitmap);
        const auto* buffer = static_cast<const uint8_t*>(
                FPDFBitmap_GetBuffer(bitmap.bitmap));
        const int stride = FPDFBitmap_GetStride(bitmap.bitmap);
        if (buffer == nullptr ||
            static_cast<int64_t>(stride) <
                    static_cast<int64_t>(width) * bytesPerPixel) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        out.resize(static_cast<size_t>(pixelCount) + 2);
        out[0] = width;
        out[1] = height;
        for (int y = 0; y < height; ++y) {
            const uint8_t* row =
                    buffer + static_cast<size_t>(y) *
                                     static_cast<size_t>(stride);
            jint* dst = out.data() + 2 +
                        static_cast<size_t>(y) *
                                static_cast<size_t>(width);
            for (int x = 0; x < width; ++x) {
                const uint8_t* px =
                        row + static_cast<size_t>(x) *
                                      static_cast<size_t>(bytesPerPixel);
                uint32_t argb;
                if (format == FPDFBitmap_Gray) {
                    argb = 0xFF000000u |
                           (static_cast<uint32_t>(px[0]) << 16) |
                           (static_cast<uint32_t>(px[0]) << 8) |
                           static_cast<uint32_t>(px[0]);
                } else if (bytesPerPixel == 4 &&
                           format != FPDFBitmap_BGRx) {
                    // BGRA / BGRA_Premul: keep the stored alpha.
                    argb = (static_cast<uint32_t>(px[3]) << 24) |
                           (static_cast<uint32_t>(px[2]) << 16) |
                           (static_cast<uint32_t>(px[1]) << 8) |
                           static_cast<uint32_t>(px[0]);
                } else {
                    // BGR / BGRx: no usable alpha, force opaque.
                    argb = 0xFF000000u |
                           (static_cast<uint32_t>(px[2]) << 16) |
                           (static_cast<uint32_t>(px[1]) << 8) |
                           static_cast<uint32_t>(px[0]);
                }
                dst[x] = static_cast<jint>(argb);
            }
        }
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }  // Bitmap destroyed, page closed, operation released; lock held.
    return MakeJavaArray<jintArray>(env, out, &JNIEnv::NewIntArray,
                                    &JNIEnv::SetIntArrayRegion);
}

// Returns the image object's still-encoded data exactly as stored
// (e.g. the DCTDecode/JPEG stream bytes), or nullptr with
// nativeLastError() set. Data over kMaxImageRawBytes (256 MiB) is
// rejected with kErrTooLarge; an image reporting no raw data is an
// error (kErrUnknown), never an empty array.
JNIEXPORT jbyteArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeImageRaw(
        JNIEnv* env, jobject, jlong token, jint pageIndex,
        jint objectIndex) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    std::vector<jbyte> out;
    try {
        ActiveOperation operation;
        PageGuard page;
        if (!LoadPageChecked(session, pageIndex, page)) return nullptr;
        FPDF_PAGEOBJECT object = LookupImageObject(page.page, objectIndex);
        if (object == nullptr) return nullptr;
        const int rawSize =
                FPDFImageObj_GetImageDataRaw(object, nullptr, 0);
        if (rawSize <= 0) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        if (static_cast<int64_t>(rawSize) > kMaxImageRawBytes) {
            gLastError = kErrTooLarge;
            return nullptr;
        }
        out.resize(static_cast<size_t>(rawSize));
        const int copied = FPDFImageObj_GetImageDataRaw(
                object, out.data(), static_cast<unsigned long>(rawSize));
        if (copied <= 0 || copied > rawSize) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        out.resize(static_cast<size_t>(copied));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }  // Page closed, operation released; gMutex still held.
    return MakeJavaArray<jbyteArray>(env, out, &JNIEnv::NewByteArray,
                                     &JNIEnv::SetByteArrayRegion);
}

// Replaces one image object's data with the given JPEG bytes in the
// live in-memory document and regenerates the page content stream.
// Returns 1 on success, 0 on failure with nativeLastError()
// classified (kErrFormat when the bytes do not start with the JPEG
// SOI marker FF D8, kErrTooLarge over 256 MiB, kErrInvalidHandle for
// a bad token/page/object/non-image). The Java array is copied once
// and never retained. Nothing is written to any file here; use
// nativeSaveCopy to persist. Note the replacement itself is not
// rolled back if content regeneration then fails.
JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeReplaceImageJpeg(
        JNIEnv* env, jobject, jlong token, jint pageIndex,
        jint objectIndex, jbyteArray jpegData) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr || jpegData == nullptr) {
        gLastError = kErrInvalidHandle;
        return 0;
    }
    const jsize jpegLength = env->GetArrayLength(jpegData);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gLastError = kErrUnknown;
        return 0;
    }
    if (static_cast<int64_t>(jpegLength) > kMaxJpegReplaceBytes) {
        gLastError = kErrTooLarge;
        return 0;
    }
    std::vector<uint8_t> jpeg;
    try {
        jpeg.resize(static_cast<size_t>(jpegLength));
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return 0;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return 0;
    }
    if (jpegLength > 0) {
        env->GetByteArrayRegion(
                jpegData, 0, jpegLength,
                reinterpret_cast<jbyte*>(jpeg.data()));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            gLastError = kErrUnknown;
            return 0;
        }
    }
    if (jpeg.size() < 2 || jpeg[0] != 0xFF || jpeg[1] != 0xD8) {
        gLastError = kErrFormat;
        return 0;
    }
    ActiveOperation operation;
    PageGuard page;
    if (!LoadPageChecked(session, pageIndex, page)) return 0;
    FPDF_PAGEOBJECT object = LookupImageObject(page.page, objectIndex);
    if (object == nullptr) return 0;
    FPDF_PAGE pages[1] = {page.page};
    MemoryFileAccess jpegAccess;
    InitMemoryFileAccess(jpegAccess, jpeg.data(), jpeg.size());
    if (!FPDFImageObj_LoadJpegFileInline(pages, 1, object,
                                         &jpegAccess.base)) {
        gLastError = kErrUnknown;
        return 0;
    }
    if (!FPDFPage_GenerateContent(page.page)) {
        gLastError = kErrUnknown;
        return 0;
    }
    gLastError = kErrNone;
    return 1;
}

// Extracts every character of one page with its box, or nullptr with
// nativeLastError() set. A page with no text is NOT an error: it
// returns the one-element array [0]. Pages with more than
// kMaxExtractChars characters are rejected with kErrTooLarge.
//
// Result layout (FloatArray): [0] charCount, then per character 5
// values: unicode, left, top, right, bottom. unicode is the exact
// code point in float form; the box is in PDF page points in PDF
// user space (origin bottom-left, y up, top >= bottom), the same
// convention as nativeSearchPage rectangles. A character whose box
// cannot be read keeps its slot with a zero box, so indices always
// match PDFium's character indices. The text page is closed on every
// path (TextPageGuard), before the page.
JNIEXPORT jfloatArray JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeExtractText(
        JNIEnv* env, jobject, jlong token, jint pageIndex) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr) {
        gLastError = kErrInvalidHandle;
        return nullptr;
    }
    std::vector<jfloat> out;
    try {
        ActiveOperation operation;
        PageGuard page;
        if (!LoadPageChecked(session, pageIndex, page)) return nullptr;
        TextPageGuard textPage;
        textPage.textPage = FPDFText_LoadPage(page.page);
        if (textPage.textPage == nullptr) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        const int charCount = FPDFText_CountChars(textPage.textPage);
        if (charCount < 0) {
            gLastError = kErrUnknown;
            return nullptr;
        }
        if (charCount > kMaxExtractChars) {
            gLastError = kErrTooLarge;
            return nullptr;
        }
        out.reserve(1 + static_cast<size_t>(charCount) * 5);
        out.push_back(static_cast<jfloat>(charCount));
        for (int i = 0; i < charCount; ++i) {
            const unsigned int unicode =
                    FPDFText_GetUnicode(textPage.textPage, i);
            double left = 0, top = 0, right = 0, bottom = 0;
            const bool haveBox = FPDFText_GetCharBox(
                                         textPage.textPage, i, &left,
                                         &right, &bottom, &top) != 0 &&
                                 std::isfinite(left) &&
                                 std::isfinite(top) &&
                                 std::isfinite(right) &&
                                 std::isfinite(bottom);
            out.push_back(static_cast<jfloat>(unicode));
            out.push_back(haveBox ? static_cast<jfloat>(left) : 0);
            out.push_back(haveBox ? static_cast<jfloat>(top) : 0);
            out.push_back(haveBox ? static_cast<jfloat>(right) : 0);
            out.push_back(haveBox ? static_cast<jfloat>(bottom) : 0);
        }
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return nullptr;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return nullptr;
    }  // Text page and page closed, operation released; lock held.
    return MakeJavaArray<jfloatArray>(env, out, &JNIEnv::NewFloatArray,
                                      &JNIEnv::SetFloatArrayRegion);
}

// Saves a full copy of the live document (including any in-memory
// changes such as a replaced image) to destinationFd and returns
// bytes written (> 0) or -1 with nativeLastError() set. Same
// destination rules as the annotated export: the destination must be
// a writable regular file and not the source file (same
// device+inode is rejected); it is truncated before saving, so on
// failure it may be empty or partially written. FPDF_SaveAsCopy runs
// with FPDF_NO_INCREMENTAL only: a full rewrite, security kept (no
// FPDF_REMOVE_SECURITY).
JNIEXPORT jlong JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeSaveCopy(
        JNIEnv*, jobject, jlong token, jint destinationFd) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr || destinationFd < 0) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    struct stat destinationStat {};
    struct stat sourceStat {};
    if (fstat(destinationFd, &destinationStat) != 0 ||
        !S_ISREG(destinationStat.st_mode)) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    if (session->fd >= 0 && fstat(session->fd, &sourceStat) == 0 &&
        sourceStat.st_dev == destinationStat.st_dev &&
        sourceStat.st_ino == destinationStat.st_ino) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    ActiveOperation operation;
    if (ftruncate(destinationFd, 0) != 0 ||
        lseek(destinationFd, 0, SEEK_SET) < 0) {
        gLastError = kErrIo;
        return -1;
    }
    ExportWriter writer;
    writer.base.version = 1;
    writer.base.WriteBlock = &ExportWriteBlock;
    writer.fd = destinationFd;
    const FPDF_BOOL saved = FPDF_SaveAsCopy(session->document,
                                            &writer.base,
                                            kSaveNoIncremental);
    if (!saved || writer.failed || writer.written <= 0) {
        gLastError = writer.failed ? kErrIo : kErrUnknown;
        return -1;
    }
    gLastError = kErrNone;
    return static_cast<jlong>(writer.written);
}

// Adds a real text layer to the live in-memory document and returns
// the number of items added, or -1 with nativeLastError() set.
// Nothing is written to any file here; use nativeSaveCopy to
// persist. The call is all-or-nothing: every wire value, page index
// and per-page object count is validated before the first insertion,
// and on any later failure every object this call inserted is
// removed (FPDFPage_RemoveObject + destroy) and every page whose
// content was already regenerated is regenerated again, leaving the
// document as it was. If that rollback itself fails the error is
// kErrUnknown and the document may retain some inserted objects.
//
// Wire format (produced by encodePdfiumTextLayer in Kotlin):
//   wireInts:   [count, per item: pageIndex, argb, coverArgb,
//                textLength]
//   wireFloats: per item [left, top, right, bottom, fontSize]
//               in PDF points (origin bottom-left, y up)
//   textUtf16:  every item's text concatenated, UTF-16 code units,
//               each slice exactly its declared textLength
//   fontBytes:  TrueType font, loaded once with
//               FPDFText_LoadFont(cid = 1, truetype) and embedded
//               as a CID font; never retained after the call.
// An item with argb == 0 becomes invisible text (render mode 3);
// coverArgb != 0 first inserts a filled rectangle over the item's
// box. The text baseline sits at bottom, the left edge at left, and
// the text is scaled horizontally to fill the box width; if the
// required scale falls outside [0.01, 100] it is clamped to the
// nearest bound (the item then under- or overfills its box) instead
// of rejecting the item and rolling back the whole batch. Text is
// inserted exactly as given: no normalization or bidi reordering
// (Arabic for logical-order search must arrive in visual order).
// Pages are processed in first-appearance order, items within a
// page in input order, and FPDFPage_GenerateContent runs once per
// modified page after its items are inserted.
JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeAddTextLayer(
        JNIEnv* env, jobject, jlong token, jintArray wireInts,
        jfloatArray wireFloats, jcharArray textUtf16,
        jbyteArray fontBytes) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    std::shared_ptr<Session> session = Lookup(token);
    if (!session || session->document == nullptr || wireInts == nullptr ||
        wireFloats == nullptr || textUtf16 == nullptr) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    auto arrayLength = [env](jarray array) -> jsize {
        const jsize length = env->GetArrayLength(array);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return -1;
        }
        return length;
    };
    const jsize intsLength = arrayLength(wireInts);
    const jsize floatsLength = arrayLength(wireFloats);
    const jsize charsLength = arrayLength(textUtf16);
    const jsize fontLength =
            fontBytes == nullptr ? 0 : arrayLength(fontBytes);
    if (intsLength < 1 || floatsLength < 0 || charsLength < 0 ||
        fontLength < 0) {
        gLastError = kErrInvalidHandle;
        return -1;
    }
    // Reject oversized wire arrays before copying any of them.
    if (intsLength > 1 + 4 * kMaxTextLayerItems ||
        floatsLength > 5 * kMaxTextLayerItems ||
        static_cast<int64_t>(charsLength) > kMaxTextLayerTotalChars ||
        static_cast<int64_t>(fontLength) > kMaxTextLayerFontBytes) {
        gLastError = kErrTooLarge;
        return -1;
    }

    std::vector<jint> ints;
    std::vector<jfloat> floats;
    std::vector<FPDF_WCHAR> chars;
    std::vector<uint8_t> font;
    std::vector<TextLayerItem> items;
    try {
        ints.resize(static_cast<size_t>(intsLength));
        env->GetIntArrayRegion(wireInts, 0, intsLength, ints.data());
        floats.resize(static_cast<size_t>(floatsLength));
        if (floatsLength > 0) {
            env->GetFloatArrayRegion(wireFloats, 0, floatsLength,
                                     floats.data());
        }
        chars.resize(static_cast<size_t>(charsLength));
        if (charsLength > 0) {
            env->GetCharArrayRegion(
                    textUtf16, 0, charsLength,
                    reinterpret_cast<jchar*>(chars.data()));
        }
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            gLastError = kErrUnknown;
            return -1;
        }
        const jint count = ints[0];
        if (count < 0 || count > kMaxTextLayerItems) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
        if (intsLength != 1 + 4 * count || floatsLength != 5 * count) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
        if (count == 0) {
            if (charsLength != 0) {
                gLastError = kErrInvalidHandle;
                return -1;
            }
            gLastError = kErrNone;
            return 0;
        }
        if (fontBytes == nullptr ||
            static_cast<int64_t>(fontLength) < kMinTextLayerFontBytes) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
        font.resize(static_cast<size_t>(fontLength));
        env->GetByteArrayRegion(fontBytes, 0, fontLength,
                                reinterpret_cast<jbyte*>(font.data()));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            gLastError = kErrUnknown;
            return -1;
        }

        items.reserve(static_cast<size_t>(count));
        int64_t charOffset = 0;
        for (jint i = 0; i < count; ++i) {
            const size_t intBase = 1 + static_cast<size_t>(i) * 4;
            const size_t floatBase = static_cast<size_t>(i) * 5;
            TextLayerItem item;
            item.pageIndex = ints[intBase];
            item.argb = static_cast<uint32_t>(ints[intBase + 1]);
            item.coverArgb = static_cast<uint32_t>(ints[intBase + 2]);
            const jint textLength = ints[intBase + 3];
            item.left = floats[floatBase];
            item.top = floats[floatBase + 1];
            item.right = floats[floatBase + 2];
            item.bottom = floats[floatBase + 3];
            item.fontSize = floats[floatBase + 4];
            if (item.pageIndex < 0 || textLength < 1 ||
                textLength > kMaxTextLayerCharsPerItem ||
                charOffset + textLength > charsLength ||
                !std::isfinite(item.left) || !std::isfinite(item.top) ||
                !std::isfinite(item.right) ||
                !std::isfinite(item.bottom) ||
                item.left < -kMaxTextLayerCoordinate ||
                item.right > kMaxTextLayerCoordinate ||
                item.bottom < -kMaxTextLayerCoordinate ||
                item.top > kMaxTextLayerCoordinate ||
                !(item.left < item.right) ||
                !(item.bottom < item.top) ||
                !std::isfinite(item.fontSize) || item.fontSize <= 0 ||
                item.fontSize > kMaxTextLayerFontSize) {
                gLastError = kErrInvalidHandle;
                return -1;
            }
            item.text.reserve(static_cast<size_t>(textLength) + 1);
            for (jint j = 0; j < textLength; ++j) {
                const FPDF_WCHAR unit =
                        chars[static_cast<size_t>(charOffset + j)];
                if (unit == 0) {
                    // An embedded NUL would silently truncate.
                    gLastError = kErrInvalidHandle;
                    return -1;
                }
                if (unit >= 0xD800 && unit <= 0xDBFF) {
                    if (j + 1 >= textLength) {
                        gLastError = kErrInvalidHandle;
                        return -1;
                    }
                    const FPDF_WCHAR next =
                            chars[static_cast<size_t>(charOffset + j + 1)];
                    if (next < 0xDC00 || next > 0xDFFF) {
                        gLastError = kErrInvalidHandle;
                        return -1;
                    }
                    item.text.push_back(unit);
                    item.text.push_back(next);
                    ++j;
                } else if (unit >= 0xDC00 && unit <= 0xDFFF) {
                    gLastError = kErrInvalidHandle;
                    return -1;
                } else {
                    item.text.push_back(unit);
                }
            }
            item.text.push_back(0);
            charOffset += textLength;
            items.push_back(std::move(item));
        }
        if (charOffset != charsLength) {
            gLastError = kErrInvalidHandle;
            return -1;
        }
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }

    ActiveOperation operation;
    const int pageCount = FPDF_GetPageCount(session->document);
    if (pageCount < 0) {
        gLastError = kErrUnknown;
        return -1;
    }
    // Distinct pages in first-appearance order, with their item
    // indices in input order.
    std::vector<jint> pageOrder;
    std::vector<std::vector<size_t>> pageItems;
    try {
        for (size_t i = 0; i < items.size(); ++i) {
            if (items[i].pageIndex >= pageCount) {
                gLastError = kErrInvalidHandle;
                return -1;
            }
            const auto it = std::find(pageOrder.begin(), pageOrder.end(),
                                      items[i].pageIndex);
            if (it == pageOrder.end()) {
                pageOrder.push_back(items[i].pageIndex);
                pageItems.push_back({i});
            } else {
                pageItems[static_cast<size_t>(it - pageOrder.begin())]
                        .push_back(i);
            }
        }
        // Pre-check every modified page (loadable, object-count cap)
        // before inserting anything anywhere.
        for (size_t p = 0; p < pageOrder.size(); ++p) {
            PageGuard page;
            page.page = FPDF_LoadPage(session->document, pageOrder[p]);
            if (page.page == nullptr) {
                gLastError = LoadPageError();
                return -1;
            }
            const int objectCount = FPDFPage_CountObjects(page.page);
            if (objectCount < 0) {
                gLastError = kErrUnknown;
                return -1;
            }
            int64_t addedObjects = 0;
            for (size_t index : pageItems[p]) {
                addedObjects += items[index].coverArgb != 0 ? 2 : 1;
            }
            if (static_cast<int64_t>(objectCount) + addedObjects >
                kMaxPageObjects) {
                gLastError = kErrTooLarge;
                return -1;
            }
        }
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }

    FontGuard fontGuard;
    fontGuard.font = FPDFText_LoadFont(
            session->document, font.data(),
            static_cast<uint32_t>(font.size()), kFontTypeTrueType,
            1 /* cid */);
    if (fontGuard.font == nullptr) {
        gLastError = kErrFormat;
        return -1;
    }

    std::vector<InsertedTextObject> inserted;
    std::vector<jint> generatedPages;
    try {
        inserted.reserve(items.size() * 2);
        generatedPages.reserve(pageOrder.size());
    } catch (const std::bad_alloc&) {
        gLastError = kErrUnknown;
        return -1;
    } catch (const std::length_error&) {
        gLastError = kErrUnknown;
        return -1;
    }

    jint failure = kErrNone;
    for (size_t p = 0; p < pageOrder.size() && failure == kErrNone; ++p) {
        PageGuard page;
        page.page = FPDF_LoadPage(session->document, pageOrder[p]);
        if (page.page == nullptr) {
            failure = LoadPageError();
            break;
        }
        for (size_t index : pageItems[p]) {
            if (!InsertTextLayerItem(session->document, fontGuard.font,
                                     page.page, items[index], inserted)) {
                failure = kErrUnknown;
                break;
            }
        }
        if (failure != kErrNone) break;
        // Record before generating: if generation fails part-way,
        // rollback must still regenerate this page after removal.
        generatedPages.push_back(pageOrder[p]);
        if (!FPDFPage_GenerateContent(page.page)) {
            failure = kErrUnknown;
            break;
        }
    }
    if (failure != kErrNone) {
        const bool rolledBack =
                RollbackTextLayer(session, inserted, generatedPages);
        gLastError = rolledBack ? failure : kErrUnknown;
        return -1;
    }
    gLastError = kErrNone;
    return static_cast<jint>(items.size());
}

// Idempotent: closing an unknown or already-closed token is a no-op success.
// Removal and document close are one critical section, so a concurrent
// page-count cannot observe a half-closed session.
JNIEXPORT jint JNICALL
Java_com_wathiq_pdfstudio_core_pdfium_PdfiumNativeBridge_nativeCloseDocument(
        JNIEnv*, jobject, jlong token) {
    std::lock_guard<std::recursive_mutex> lock(gMutex);
    auto it = gSessions.find(token);
    if (it == gSessions.end()) {
        gLastError = kErrNone;
        return kErrNone;
    }
    std::shared_ptr<Session> session = it->second;
    gSessions.erase(it);
    if (session->document != nullptr) {
        ++gActiveOperations;
        FPDF_CloseDocument(session->document);
        --gActiveOperations;
        session->document = nullptr;
    }
    if (session->fd >= 0) {
        close(session->fd);
        session->fd = -1;
    }
    MaybeDestroyLibraryLocked();
    gLastError = kErrNone;
    return kErrNone;
}

}  // extern "C"
