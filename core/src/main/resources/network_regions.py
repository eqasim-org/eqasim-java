"""GeoPackage/GeoParquet boundary I/O only. Spatial classification runs once in Java."""
import sys,json,sqlite3,io
from pathlib import Path
import geopandas as gpd
import pandas as pd

operation,source,target=sys.argv[1:4]
MODEL_KEY=b'eqasim:penaltyModel'
MODEL_URI='https://eqasim.org/network-parameters/penalty-model/v1'
is_parquet=source.lower().endswith(('.parquet','.geoparquet'))
def read_model():
    if is_parquet:
        import pyarrow.parquet as pq
        value=(pq.read_metadata(source).metadata or {}).get(MODEL_KEY)
        return value.decode('utf-8') if value else None
    with sqlite3.connect(Path(source).resolve().as_uri()+'?mode=ro',uri=True) as connection:
        if not connection.execute("SELECT 1 FROM sqlite_master WHERE name='gpkg_metadata'").fetchone(): return None
        row=connection.execute('SELECT metadata FROM gpkg_metadata WHERE md_standard_uri=?',(MODEL_URI,)).fetchone()
        return row[0] if row else None

def write_gpkg_model(model):
    with sqlite3.connect(target) as connection:
        if model is None:
            if connection.execute("SELECT 1 FROM sqlite_master WHERE name='gpkg_metadata'").fetchone():
                if connection.execute("SELECT 1 FROM sqlite_master WHERE name='gpkg_metadata_reference'").fetchone():
                    connection.execute('DELETE FROM gpkg_metadata_reference WHERE md_file_id IN (SELECT id FROM gpkg_metadata WHERE md_standard_uri=?)',(MODEL_URI,))
                connection.execute('DELETE FROM gpkg_metadata WHERE md_standard_uri=?',(MODEL_URI,))
            return
        connection.executescript("""
            CREATE TABLE IF NOT EXISTS gpkg_metadata (
                id INTEGER PRIMARY KEY, md_scope TEXT NOT NULL DEFAULT 'dataset',
                md_standard_uri TEXT NOT NULL, mime_type TEXT NOT NULL DEFAULT 'text/xml', metadata TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS gpkg_metadata_reference (
                reference_scope TEXT NOT NULL, table_name TEXT, column_name TEXT, row_id_value INTEGER,
                timestamp DATETIME NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
                md_file_id INTEGER NOT NULL, md_parent_id INTEGER,
                FOREIGN KEY(md_file_id) REFERENCES gpkg_metadata(id), FOREIGN KEY(md_parent_id) REFERENCES gpkg_metadata(id));
            CREATE TABLE IF NOT EXISTS gpkg_extensions (
                table_name TEXT, column_name TEXT, extension_name TEXT NOT NULL,
                definition TEXT NOT NULL, scope TEXT NOT NULL, UNIQUE(table_name,column_name,extension_name));
        """)
        for table in ('gpkg_metadata','gpkg_metadata_reference'):
            if not connection.execute('SELECT 1 FROM gpkg_extensions WHERE table_name=? AND extension_name=?',(table,'gpkg_metadata')).fetchone():
                connection.execute('INSERT INTO gpkg_extensions VALUES (?,NULL,?,?,?)',
                    (table,'gpkg_metadata','http://www.geopackage.org/spec/#extension_metadata','read-write'))
        row=connection.execute('SELECT id FROM gpkg_metadata WHERE md_standard_uri=?',(MODEL_URI,)).fetchone()
        if row: connection.execute("UPDATE gpkg_metadata SET mime_type='application/json',metadata=? WHERE id=?",(model,row[0]))
        else:
            identifier=connection.execute("INSERT INTO gpkg_metadata(md_scope,md_standard_uri,mime_type,metadata) VALUES ('dataset',?,'application/json',?)",(MODEL_URI,model)).lastrowid
            connection.execute("INSERT INTO gpkg_metadata_reference(reference_scope,md_file_id) VALUES ('geopackage',?)",(identifier,))
frame=gpd.read_parquet(source) if source.lower().endswith(('.parquet','.geoparquet')) else gpd.read_file(source)
if 'name' not in frame: raise ValueError('Region table requires a name column')
if operation=='read':
    if frame.geometry.notna().any():
        if frame.crs is None: raise ValueError('Region polygons must declare their CRS')
        frame=frame.to_crs(target)
    rows=[]
    for _,row in frame.iterrows():
        fields={'name'}|{road+suffix for road in ('motorway','primary','secondary','tertiary','residential') for suffix in ('','_min','_max')}
        values={k:(None if pd.isna(v) else v.item() if hasattr(v,'item') else v) for k,v in row.items() if k in fields or k.startswith('v2_')}
        geometry=row[frame.geometry.name]
        values['wkb']=None if geometry is None or geometry.is_empty else geometry.wkb_hex
        rows.append(values)
    print(json.dumps({'rows':rows,'model':read_model()},allow_nan=False))
else:
    document=json.load(sys.stdin)
    updates,model=document['rows'],document.get('model')
    # The prefix is reserved for the selected model, so a V1 export cannot retain stale V2 coefficients.
    frame=frame.drop(columns=[column for column in frame.columns if column.startswith('v2_')])
    if 'global' not in set(frame['name']):
        crs,geometry_column=frame.crs,frame.geometry.name
        frame=pd.concat([frame,gpd.GeoDataFrame([{'name':'global',geometry_column:None}],geometry=geometry_column,crs=crs)],ignore_index=True)
        frame=gpd.GeoDataFrame(frame,geometry=geometry_column,crs=crs)
    for name,columns in updates.items():
        for column,value in columns.items(): frame.loc[frame['name']==name,column]=value
    if target.lower().endswith(('.parquet','.geoparquet')):
        import pyarrow.parquet as pq
        buffer=io.BytesIO()
        frame.to_parquet(buffer,index=False)
        buffer.seek(0)
        table=pq.read_table(buffer)
        metadata=dict(table.schema.metadata or {})
        if is_parquet:
            metadata.update({k:v for k,v in (pq.read_metadata(source).metadata or {}).items()
                             if k not in (b'geo',b'pandas',b'ARROW:schema',MODEL_KEY)})
        metadata.pop(MODEL_KEY,None)
        if model is not None: metadata[MODEL_KEY]=model.encode('utf-8')
        pq.write_table(table.replace_schema_metadata(metadata),target)
    else:
        frame.to_file(target,layer='regions',driver='GPKG',index=False)
        write_gpkg_model(model)
