"""Read selected tables from a mysqldump without connecting to MySQL or executing SQL."""
import re


def insert_rows(statement):
    cursor = statement.index(' VALUES ') + len(' VALUES ')
    escapes = {'0': '\0', 'b': '\b', 'n': '\n', 'r': '\r', 't': '\t', 'Z': '\x1a'}
    while cursor < len(statement):
        if statement[cursor] != '(':
            raise ValueError('Invalid INSERT tuple')
        cursor += 1
        row = []
        while True:
            if statement[cursor] == "'":
                cursor += 1
                value = []
                while cursor < len(statement):
                    char = statement[cursor]
                    cursor += 1
                    if char == '\\':
                        value.append(escapes.get(statement[cursor], statement[cursor]))
                        cursor += 1
                    elif char == "'":
                        if statement[cursor:cursor + 1] != "'":
                            break
                        value.append("'")
                        cursor += 1
                    else:
                        value.append(char)
                row.append(''.join(value))
            else:
                end = cursor
                while statement[end] not in ',)':
                    end += 1
                token = statement[cursor:end].strip()
                row.append(None if token == 'NULL' else token)
                cursor = end
            delimiter = statement[cursor]
            cursor += 1
            if delimiter == ')':
                break
            if delimiter != ',':
                raise ValueError('Invalid INSERT column separator')
        yield row
        if cursor == len(statement) or statement[cursor] == ';':
            return
        if statement[cursor:cursor + 1] != ',':
            raise ValueError('Invalid INSERT row separator')
        cursor += 1


def read_tables(path, tables):
    """Yield source records in dump order. Column order is taken from each CREATE TABLE."""
    columns = {}
    current = None
    with path.open(encoding='utf-8') as stream:
        for line in stream:
            if line.startswith('CREATE TABLE '):
                name = line.split('\x60', 2)[1]
                current = name if name in tables else None
                if current:
                    columns[current] = []
            elif current:
                match = re.match(r'\s+\x60([^\x60]+)\x60', line)
                if match:
                    columns[current].append(match[1])
                elif line.startswith(')'):
                    current = None
            if not line.startswith('INSERT INTO \x60'):
                continue
            name = line.split('\x60', 2)[1]
            if name in tables:
                for row in insert_rows(line):
                    yield name, dict(zip(columns[name], row, strict=True))
