### Sample queries and rules to remember (not much, dw)
 
### Default Rules to remember:
- Start with filefind (no quotes, just the word)
- Query must be enclosed within "" (double quotes).
- Any string literals in the query (file names, directory names, etc) must be enclosed in '' (single quotes)
- Basic form: `filefind "find file where <condition>"`

### Examples

**Basic Retrieval of a PDF file:** `filefind "find file where ext = pdf"`

**Retrieval with name:** `filefind "find file where name like '<name>'"`

**Retrieval with date-modified:** `filefind "find file where date-modified < 30"`

**Retrieval with size:** `filefind "find file where size < 1"` (defaults to MB)

**Retrieval with created:** `filefind "find file where created = recently"` (defaults to the last 15 days)

**Retrieval with directory mentioned:** `filefind "find file from 'C:\Users\<Directory Name>'"`

**Retrieval with condition chaining:** `filefind "find file where name like <name> and ext = pdf"` (finds a PDF file with the matching name)