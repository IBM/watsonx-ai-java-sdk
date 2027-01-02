---
id: create-schema-service
title: Create Schema Service
---

# Create Schema Service

The `CreateSchemaService` provides functionality to automatically generate document schemas from files. It analyzes documents and extracts structured field definitions, enabling automated schema creation for downstream [Text Extraction](../text-extraction-service) and [Text Classification](../text-classification-service) services.

## Quick Start

```java
CreateSchemaService service = CreateSchemaService.builder()
    .apiKey(WATSONX_API_KEY)
    .projectId(WATSONX_PROJECT_ID)
    .baseUrl(CloudRegion.DALLAS)
    .cosUrl(CosUrl.US_SOUTH)
    .documentReference(CosReference.of(CONNECTION_ID, BUCKET_NAME))
    .build();

var properties = CreateSchemaParameters.builder()
    .languages(Language.ENGLISH)
    .mode(Mode.HIGH_QUALITY)
    .removeUploadedFile(true)
    .timeout(Duration.ofMinutes(10))
    .build();

var result = 
    service.uploadCreateSchemaAndFetch(new File("path/to/invoice.pdf"), properties);

System.out.println("Document Type: " + result.schema().documentType());
System.out.println("Description:   " + result.schema().documentDescription());
System.out.println("Schema: "        + result.schema());
// → Document Type: Invoice
// → Description:   A vendor-issued invoice listing purchased items, prices, and payment information.
// → Schema:  Complete schema
```

---

## Overview

The `CreateSchemaService` enables you to:

- Automatically generate document schemas with field definitions from documents.
- Upload local files or input streams directly to COS before schema creation.
- Extract grounding hints with bounding box coordinates for field localization.
- Configure OCR settings for language, rotation correction, and processing mode.
- Control extraction quality, page limits, and semantic model configuration.

---

## Service Configuration

### Basic Setup

```java
CreateSchemaService service = CreateSchemaService.builder()
    .apiKey(WATSONX_API_KEY)
    .projectId(WATSONX_PROJECT_ID)
    .baseUrl(CloudRegion.DALLAS)
    .cosUrl(CosUrl.US_SOUTH)
    .documentReference(CosReference.of(CONNECTION_ID, BUCKET_NAME))
    .build();
```

### Input in a managed container

```java
CreateSchemaService service = CreateSchemaService.builder()
    .apiKey(WATSONX_API_KEY)
    .spaceId(WATSONX_SPACE_ID)
    .baseUrl(CloudRegion.DALLAS)
    .documentReference(ContainerReference.of())
    .build();

CreateSchemaResponse response = service.startCreateSchema("reports/invoice.pdf");
```

With `ContainerReference.of()`, the path comes from the method argument. A fixed input such as `ContainerReference.of("reports/invoice.pdf")` takes precedence for the job, uploads and automatic source cleanup. For uploads or automatic source cleanup, use a fixed path that names a file. The explicit `deleteFile` method uses the object key you pass.

For uploads or cleanup, the service looks up the project or space's IBM Cloud Object Storage. With a custom ML endpoint, set `platformUrl` to the data platform base URL. For a project you can also supply a `ProjectService`. Use a `CosReference` with `cosUrl` for direct file access to an explicitly configured bucket.

### Using a Separate COS Authenticator

If your **Cloud Object Storage** uses different credentials than your **watsonx.ai** service, provide a dedicated `cosAuthenticator`:

```java
CreateSchemaService service = CreateSchemaService.builder()
    .apiKey(WATSONX_API_KEY)
    .cosAuthenticator(IBMCloudAuthenticator.withKey(COS_API_KEY)) // separate COS authenticator
    .projectId(WATSONX_PROJECT_ID)
    .baseUrl(CloudRegion.DALLAS)
    .cosUrl(CosUrl.US_SOUTH)
    .documentReference(CosReference.of(CONNECTION_ID, BUCKET_NAME))
    .build();
```

### Builder Parameters

| Parameter | Type | Required | Description |
|-----------|------|----------|-------------|
| `apiKey` | String | Conditional | API key for IBM Cloud authentication |
| `authenticator` | Authenticator | Conditional | Custom authentication (alternative to `apiKey`) |
| `cosAuthenticator` | Authenticator | No | Separate authenticator for COS operations (defaults to main authenticator) |
| `projectId` | String | Conditional | Project ID where schema creation will be performed |
| `spaceId` | String | Conditional | Space ID (alternative to `projectId`) |
| `baseUrl` | String/CloudRegion | Yes | watsonx.ai service base URL |
| `cosUrl` | String/CosUrl | Conditional | COS endpoint for direct operations on a `CosReference`. Optional endpoint override for an IBM Cloud space container |
| `platformUrl` | String | Conditional | Data platform base URL for container metadata when the ML URL does not map to a known `CloudRegion` |
| `projectService` | ProjectService | No | Service for project metadata lookup when using `ContainerReference` |
| `documentReference` | DocumentReference | Yes | COS connection and bucket or managed container for input documents |
| `timeout` | Duration | No | Request timeout (default: 60 seconds) |
| `logRequests` | Boolean | No | Enable request logging (default: false) |
| `logResponses` | Boolean | No | Enable response logging (default: false) |
| `httpClient` | HttpClient | No | Custom HTTP client |
| `verifySsl` | Boolean | No | SSL certificate verification (default: true) |
| `version` | String | No | API version override |

> Either `apiKey` or `authenticator` must be provided. Either `projectId` or `spaceId` must be specified.

---

With the default COS client, uploads are staged in a temporary file before transmission so retries can resend the complete content. This also applies to local file uploads through this service. `java.io.tmpdir` must be writable and have capacity for the entire upload, and may use memory-backed storage in some environments. Input streams are closed after copying. Temporary file cleanup is attempted when the upload finishes or fails.

## Examples

The simplest way to create a schema is to use the `uploadCreateSchemaAndFetch` method. This uploads a file and generates the schema in one call.

**From a local file:**

```java
var result = service.uploadCreateSchemaAndFetch(new File("invoice.pdf"));
System.out.println("Document Type:   " + result.schema().documentType());
System.out.println("Description:     " + result.schema().documentDescription());
System.out.println("Schema: "          + result.schema());
// → Document Type:   Invoice
// → Description:     A vendor-issued invoice ...
// → Schema:          Complete schema
```

With parameters:

```java
var parameters = CreateSchemaParameters.builder()
    .mode(Mode.HIGH_QUALITY)
    .languages(Language.ENGLISH)
    .enableGrounding(true)
    .maxPagesToProcess(10)
    .build();

var result = service.uploadCreateSchemaAndFetch(new File("invoice.pdf"), parameters);
```

**Automatic file cleanup**

Set `removeUploadedFile(true)` to request asynchronous deletion of the input from COS after the service reports `completed` or `failed`.

```java
var parameters = CreateSchemaParameters.builder()
    .mode(Mode.HIGH_QUALITY)
    .languages(Language.ENGLISH)
    .removeUploadedFile(true)
    .build();

service.uploadCreateSchemaAndFetch(new File("invoice.pdf"), parameters);
```

`removeUploadedFile` applies to synchronous operations, including `createSchemaAndFetch` for a file already in COS. Timeouts and errors that prevent the SDK from confirming a terminal result preserve the input. For asynchronous operations, use `service.deleteFile(BUCKET_NAME, fileName)` after confirming processing has ended.

### Grounding Hints

When `enableGrounding(true)` is set, you get field localization data with bounding box coordinates:

```java
var parameters = CreateSchemaParameters.builder()
    .mode(Mode.HIGH_QUALITY)
    .enableGrounding(true)
    .build();

var result = service.uploadCreateSchemaAndFetch(new File("invoice.pdf"), parameters);
GroundingHints hints = result.groundingHints();
List<Double> bbox = hints.bbox("invoice_number");
// Returns [x1, y1, x2, y2] where (x1,y1) is top-left, (x2,y2) is bottom-right
```

### Using Generated Schema for Extraction

Generated schemas can be used directly with the [Text Extraction Service](../text-extraction-service) for structured data extraction.

**Complete workflow example:**

```java
// Step 1: Set up Create Schema Service
CreateSchemaService createSchemaService = CreateSchemaService.builder()
    .apiKey(WATSONX_API_KEY)
    .projectId(WATSONX_PROJECT_ID)
    .baseUrl(CloudRegion.DALLAS)
    .cosUrl(CosUrl.US_SOUTH)
    .documentReference(CosReference.of(CONNECTION_ID, BUCKET_NAME))
    .build();

// Step 2: Generate schema from a sample document
var schemaResult = createSchemaService.uploadCreateSchemaAndFetch(
    new File("invoice.pdf"),
    CreateSchemaParameters.builder()
        .languages(Language.ENGLISH)
        .mode(Mode.HIGH_QUALITY)
        .timeout(Duration.ofMinutes(10))
        .removeUploadedFile(true)
        .build()
);

// Step 3: Set up Text Extraction Service
TextExtractionService textExtractionService = TextExtractionService.builder()
    .apiKey(WATSONX_API_KEY)
    .projectId(WATSONX_PROJECT_ID)
    .baseUrl(CloudRegion.DALLAS)
    .cosUrl(CosUrl.US_SOUTH)
    .documentReference(CosReference.of(CONNECTION_ID, BUCKET_NAME))
    .resultReference(CosReference.of(CONNECTION_ID, RESULT_BUCKET_NAME))
    .build();

// Step 4: Use the generated schema for extraction
TextExtractionParameters extractionParams = TextExtractionParameters.builder()
    .languages(Language.ENGLISH)
    .mode(Mode.HIGH_QUALITY)
    .timeout(Duration.ofMinutes(10))
    .removeUploadedFile(true)
    .kvpMode(KvpMode.GENERIC_WITH_SEMANTIC)
    .semanticConfig(
        TextExtractionSemanticConfig.builder()
            .schemas(schemaResult.schema())  // Use the auto-generated schema
            .build()
    )
    .build();

// Step 5: Extract data from documents using the schema
String extractedData = textExtractionService.uploadExtractAndFetch(
    new File("invoice.pdf"),
    extractionParams
);

System.out.println("Extracted Data:\n" + extractedData);
// → Extracted Data:
// → ## VENDOR NAME
// → Invoice Number: INV-12345
// → Date: 2024-01-15
// → Total Amount: $1,234.56
// → ...
```

**Key benefits of this approach:**

- **Automatic field detection**: No need to manually define schema fields
- **Consistent extraction**: The same schema can be reused across similar documents
- **Reduced setup time**: Generate schemas from sample documents in minutes
- **Improved accuracy**: Schemas are optimized for your specific document types

**Best practices:**

1. **Use representative samples**: Generate schemas from documents that contain all expected fields
2. **Enable grounding**: Use `enableGrounding(true)` to verify field locations
3. **Reuse schemas**: Save generated schemas and reuse them for batch processing
4. **Validate results**: Review the generated schema before using it in production

### Managing Requests

`cancelRequest(id)` cancels a schema creation job and retains its metadata. `deleteRequestPermanently(id)` also removes the job metadata.

```java
boolean cancelled = service.cancelRequest(jobId);
boolean deleted = service.deleteRequestPermanently(jobId);
```

Both return `false` when the job is missing. `deleteRequest(id)` retains its cancellation behavior. The overload with delete parameters supports per-call scope overrides.

> Deleting a non-existent ID returns `false`.

---

## Schema Creation Parameters

`CreateSchemaParameters` controls how schema creation is performed per request.

### Builder Reference

| Parameter | Type | Description |
|-----------|------|-------------|
| `mode` | Mode | Processing quality: `STANDARD` (faster) or `HIGH_QUALITY` (more accurate, slower) |
| `ocrMode` | OcrMode | OCR processing mode: `DISABLED`, `ENABLED`, `FORCED`, or `AUTO`. Defaults to `DISABLED` when unset. Use `AUTO` to let the service choose automatically |
| `autoRotationCorrection` | Boolean | Automatically correct document rotation before OCR |
| `languages` | Language... | Expected languages in the document (ISO 639) |
| `additionalPromptInstructions` | String | Custom instructions to guide schema generation |
| `enableGrounding` | Boolean | Include bounding box coordinates for field localization |
| `maxPagesToProcess` | Integer | Maximum number of pages to analyze for schema creation |
| `semanticConfig` | CreateSchemaSemanticConfig | Semantic model configuration |
| `removeUploadedFile` | Boolean | Delete the uploaded file from COS after schema creation (synchronous only) |
| `documentReference` | DocumentReference | Override the default `CosReference` or `ContainerReference` |
| `timeout` | Duration | Override the service-level timeout for this request (synchronous only) |
| `projectId` | String | Override the default Project ID |
| `spaceId` | String | Override the default Space ID |
| `transactionId` | String | Request tracking ID |

### Processing Modes

| Value | Description |
|-------|-------------|
| `Mode.STANDARD` | Faster processing with standard accuracy |
| `Mode.HIGH_QUALITY` | Slower processing with higher accuracy and better field detection |

### OCR Modes

| Value | Sent to API | Description |
|-------|-------------|-------------|
| `OcrMode.AUTO` | `""` (empty) | Service automatically selects the best OCR option |
| `OcrMode.DISABLED` | `"disabled"` | OCR is disabled. The document must contain native text |
| `OcrMode.ENABLED` | `"enabled"` | OCR is applied when the service determines it is needed |
| `OcrMode.FORCED` | `"forced"` | OCR is always applied regardless of document content |

### Using a Custom Foundation Model

Override the default model (`mistral-small-3-1-24b-instruct-2503`) with `defaultModelName`:

```java
CreateSchemaSemanticConfig semanticConfig = CreateSchemaSemanticConfig.builder()
    .defaultModelName("mistralai/mistral-small-3-1-24b-instruct-2503")
    .build();

CreateSchemaParameters parameters = CreateSchemaParameters.builder()
    .mode(Mode.HIGH_QUALITY)
    .semanticConfig(semanticConfig)
    .build();

var result = 
    service.uploadCreateSchemaAndFetch(new File("invoice.pdf"), parameters);
```

---

## CreateSchemaResponse

Returned by `startCreateSchema`, `uploadAndStartCreateSchema`, and `fetchRequest`.

| Field | Type | Description |
|-------|------|-------------|
| `metadata().id()` | String | Unique identifier for the schema creation request |
| `metadata().createdAt()` | String | Timestamp when the request was created |
| `metadata().modifiedAt()` | String | Timestamp of the last update |
| `metadata().projectId()` | String | Project ID associated with the request |
| `entity().results()` | CreateSchemaResult | The current schema creation result |
| `entity().documentReference()` | DataReference | Reference to the input document in COS |
| `entity().parameters()` | Parameters | Parameters used for this schema creation |

### CreateSchemaResult

| Field | Type | Description |
|-------|------|-------------|
| `status()` | String | Current status: `submitted`, `running`, `completed`, or `failed` |
| `runningAt()` | String | Timestamp when processing started |
| `completedAt()` | String | Timestamp when processing completed or failed |
| `numberPagesProcessed()` | Integer | Number of pages processed |
| `totalPages()` | Integer | Total number of pages in the document |
| `schema()` | Schema | The generated document schema with field definitions |
| `groundingHints()` | GroundingHints | Field localization data with bounding boxes (if enabled) |
| `error()` | Error | Error details if status is `failed` |

### Schema

| Field | Type | Description |
|-------|------|-------------|
| `documentType()` | String | The identified document type (e.g., "Invoice", "Contract") |
| `documentDescription()` | String | A natural language description of the document |
| `fields()` | Map&lt;String, KvpField&gt; | Map of field names to field definitions |

### KvpField

Each field in the schema contains:

| Field | Type | Description |
|-------|------|-------------|
| `description()` | String | Natural language description of the field |
| `example()` | String | Example value for the field |

---

## Related Resources

- [Text Extraction Service](../text-extraction-service) - Extract data using generated schemas
- [Text Classification Service](../text-classification-service) - Classify documents using schemas
- [Create Schema API Reference](https://cloud.ibm.com/apidocs/watsonx-ai#create-schema)
